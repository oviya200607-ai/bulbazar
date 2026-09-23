#!/usr/bin/env python3
"""Rewrite dynamic ConvInteger blocks into Android-compatible float Conv blocks.

The published INT8 IndicConformer export uses the pattern

  DynamicQuantizeLinear -> ConvInteger -> Cast -> Mul(scales)

ONNX Runtime's Android ARM CPU package does not implement ConvInteger.  This
rewrite keeps the stored weights quantized, dequantizes only at runtime, and
replaces the unsupported block with

  DynamicQuantizeLinear -> DequantizeLinear -> Conv

MatMulInteger attention layers are intentionally left quantized.
"""

from __future__ import annotations

import argparse
from pathlib import Path

import onnx
from onnx import helper


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser()
    parser.add_argument("input", type=Path)
    parser.add_argument("output", type=Path)
    return parser.parse_args()


def only(items: list[onnx.NodeProto], label: str) -> onnx.NodeProto:
    if len(items) != 1:
        raise RuntimeError(f"Expected one {label}, found {len(items)}")
    return items[0]


def rewrite(input_path: Path, output_path: Path) -> int:
    model = onnx.load_model(input_path, load_external_data=False)
    nodes = list(model.graph.node)
    producer = {output: node for node in nodes for output in node.output}
    consumers: dict[str, list[onnx.NodeProto]] = {}
    for node in nodes:
        for name in node.input:
            consumers.setdefault(name, []).append(node)

    remove_ids: set[int] = set()
    replacements: dict[int, list[onnx.NodeProto]] = {}
    rewritten = 0

    for conv_integer in (node for node in nodes if node.op_type == "ConvInteger"):
        if len(conv_integer.input) != 4 or len(conv_integer.output) != 1:
            raise RuntimeError(f"Unsupported ConvInteger signature: {conv_integer.name}")

        x_quant, weight_quant, x_zero_point, weight_zero_point = conv_integer.input
        quantizer = producer.get(x_quant)
        if quantizer is None or quantizer.op_type != "DynamicQuantizeLinear":
            raise RuntimeError(f"Missing activation quantizer for {conv_integer.name}")
        if len(quantizer.output) != 3 or quantizer.output[2] != x_zero_point:
            raise RuntimeError(f"Unexpected activation quantizer outputs for {conv_integer.name}")
        x_scale = quantizer.output[1]

        cast = only(consumers.get(conv_integer.output[0], []), f"Cast after {conv_integer.name}")
        if cast.op_type != "Cast" or len(cast.output) != 1:
            raise RuntimeError(f"Unexpected Cast block after {conv_integer.name}")

        output_scale_mul = only(consumers.get(cast.output[0], []), f"output scale Mul after {conv_integer.name}")
        if output_scale_mul.op_type != "Mul" or len(output_scale_mul.output) != 1:
            raise RuntimeError(f"Unexpected scale block after {conv_integer.name}")
        scale_product_name = next((name for name in output_scale_mul.input if name != cast.output[0]), None)
        scale_product = producer.get(scale_product_name or "")
        if scale_product is None or scale_product.op_type != "Mul":
            raise RuntimeError(f"Missing quantization scale product for {conv_integer.name}")
        weight_scale = next((name for name in scale_product.input if name != x_scale), None)
        if not weight_scale:
            raise RuntimeError(f"Missing weight scale for {conv_integer.name}")

        safe_name = conv_integer.name.replace("/", "_") or f"conv_{rewritten}"
        x_float = f"{conv_integer.output[0]}_activation_float"
        weight_float = f"{conv_integer.output[0]}_weight_float"
        replacements[id(conv_integer)] = [
                helper.make_node(
                    "DequantizeLinear",
                    [x_quant, x_scale, x_zero_point],
                    [x_float],
                    name=f"{safe_name}_activation_dequantize",
                ),
                helper.make_node(
                    "DequantizeLinear",
                    [weight_quant, weight_scale, weight_zero_point],
                    [weight_float],
                    name=f"{safe_name}_weight_dequantize",
                ),
                helper.make_node(
                    "Conv",
                    [x_float, weight_float],
                    list(output_scale_mul.output),
                    name=f"{safe_name}_android_conv",
                    **{
                        attribute.name: helper.get_attribute_value(attribute)
                        for attribute in conv_integer.attribute
                    },
                ),
            ]
        remove_ids.update((id(cast), id(output_scale_mul)))
        rewritten += 1

    if rewritten == 0:
        raise RuntimeError("No ConvInteger nodes found; refusing to emit an unchanged model")

    kept: list[onnx.NodeProto] = []
    for node in nodes:
        if id(node) in replacements:
            kept.extend(replacements[id(node)])
        elif id(node) not in remove_ids:
            kept.append(node)
    del model.graph.node[:]
    model.graph.node.extend(kept)
    onnx.checker.check_model(model)
    output_path.parent.mkdir(parents=True, exist_ok=True)
    onnx.save_model(model, output_path)
    return rewritten


def main() -> None:
    args = parse_args()
    count = rewrite(args.input.resolve(), args.output.resolve())
    print(f"Rewrote {count} ConvInteger nodes: {args.output}")


if __name__ == "__main__":
    main()
