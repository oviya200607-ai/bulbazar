/**
 * iTantra Edge — UNO Q Port 8080 Dashboard Live Bidirectional Widget
 *
 * Reads live bidirectional Android communication data from the independent
 * Android backend running on port 8082 (http://<hub-host>:8082) without
 * altering port 80, 8080, 8081, 8083, or 8085 services.
 */
(function () {
  const ROOT_ID = "itantra-hub-live-widget";
  const API_BASE =
    window.ITANTRA_HUB_API_BASE ||
    `${window.location.protocol}//${window.location.hostname || "10.42.0.1"}:8082`;

  function ensureContainer() {
    let el = document.getElementById(ROOT_ID);
    if (!el) {
      el = document.createElement("section");
      el.id = ROOT_ID;
      el.style.cssText =
        "margin:16px 0;padding:16px;border-radius:14px;background:#0f172a;color:#e2e8f0;font-family:system-ui,sans-serif;border:1px solid rgba(56,189,248,0.3)";
      document.body.appendChild(el);
    }
    return el;
  }

  function esc(str) {
    return String(str == null ? "" : str)
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;");
  }

  function fmtTime(iso) {
    if (!iso) return "";
    const m = String(iso).match(/T(\d{2}:\d{2})/);
    return m ? m[1] : iso;
  }

  function render(snapshot) {
    const root = ensureContainer();
    if (!snapshot || !snapshot.ok) {
      root.innerHTML = `<div style='color:#f87171'>Waiting for iTantra UNO Q Hub API at ${esc(API_BASE)}...</div>`;
      return;
    }
    const stats = snapshot.stats || {};
    const devices = snapshot.devices || [];
    const convs = snapshot.conversations || [];
    const msgsByConv = {};
    (snapshot.messages || []).forEach((m) => {
      (msgsByConv[m.conversation_id] = msgsByConv[m.conversation_id] || []).push(m);
    });

    const deviceRows = devices
      .map(
        (d) => `
      <div style="display:flex;justify-content:space-between;padding:6px 8px;margin:4px 0;background:rgba(255,255,255,0.05);border-radius:8px;font-size:12px;">
        <div>
          <strong>${esc(d.user_name)}</strong>
          <span style="color:#94a3b8">(${esc(d.device_id)})</span>
          <span style="margin-left:6px;padding:2px 6px;border-radius:6px;background:${d.role === "RESCUER" ? "#0369a1" : "#334155"};font-size:10px;">${esc(d.role)}</span>
        </div>
        <span style="font-weight:700;color:${d.connection_status === "ONLINE" ? "#34d399" : "#94a3b8"}">${esc(d.connection_status)}</span>
      </div>`
      )
      .join("");

    const convCards = convs
      .map((c) => {
        const msgs = msgsByConv[c.conversation_id] || [];
        const timeline = msgs
          .map((m) => {
            const meta = m.metadata || {};
            const loc =
              meta.latitude && meta.longitude
                ? ` [GPS: ${Number(meta.latitude).toFixed(5)}, ${Number(meta.longitude).toFixed(5)}]`
                : "";
            const att = m.attachment_id
              ? ` [<a style="color:#38bdf8" href="${esc(API_BASE)}/api/media/${esc(m.attachment_id)}" target="_blank">${esc(m.original_file_name || m.attachment_id)}</a>]`
              : "";
            const who =
              m.sender_role === "RESCUER"
                ? `Rescue (${esc(m.sender_user_name)})`
                : `Victim (${esc(m.sender_user_name)})`;
            return `<div style="padding:4px 0;border-bottom:1px solid rgba(255,255,255,0.06);font-size:12px;">
              <span style="color:#94a3b8">${esc(fmtTime(m.sent_at))}</span> —
              <strong style="color:${m.sender_role === "RESCUER" ? "#38bdf8" : "#fbbf24"}">${who}:</strong>
              ${esc(m.message_content)}${esc(loc)}${att}
              <span style="float:right;color:#94a3b8;font-size:10px;">[${esc(m.priority)} · ${esc(m.delivery_status)}]</span>
            </div>`;
          })
          .join("");

        return `
        <div style="margin:10px 0;padding:12px;border-radius:10px;background:${c.emergency_priority === "EMERGENCY" ? "rgba(220,38,38,0.18)" : "rgba(255,255,255,0.04)"};border:1px solid ${c.emergency_priority === "EMERGENCY" ? "rgba(248,113,113,0.5)" : "rgba(255,255,255,0.12)"};">
          <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:8px;">
            <div>
              <strong style="font-size:14px;">${esc(c.victim_name)}</strong>
              <span style="color:#94a3b8;font-size:12px;"> · ${esc(c.victim_device_id)} · Conv ${esc(c.conversation_id)}</span>
            </div>
            <div style="font-size:11px;">
              <span style="padding:2px 8px;border-radius:999px;background:#1e293b;margin-right:6px;">Rescuer: ${esc(c.rescuer_name || "Unassigned")}</span>
              <span style="padding:2px 8px;border-radius:999px;background:${c.emergency_priority === "EMERGENCY" ? "#b91c1c" : "#0284c7"}">${esc(c.emergency_priority)} · ${esc(c.conversation_status)}</span>
            </div>
          </div>
          ${timeline || "<div style='color:#94a3b8;font-size:12px;'>No messages yet</div>"}
        </div>`;
      })
      .join("");

    root.innerHTML = `
      <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;">
        <h3 style="margin:0;font-size:16px;">iTantra UNO Q Bidirectional Dispatch (API :8082)</h3>
        <span style="font-size:12px;color:#38bdf8;">Online: ${stats.victims_online || 0} Victims · ${stats.rescuers_online || 0} Rescuers · Pending: ${stats.pending_deliveries || 0} · SOS: ${stats.active_sos || 0}</span>
      </div>
      <div style="margin-bottom:12px;">${deviceRows || "<div style='color:#94a3b8;font-size:12px;'>No registered devices yet</div>"}</div>
      <div>${convCards || "<div style='color:#94a3b8;font-size:12px;'>No emergency conversations yet</div>"}</div>
    `;
  }

  async function refresh() {
    try {
      const headers = {};
      if (window.ITANTRA_OPERATOR_TOKEN) headers["X-Operator-Token"] = window.ITANTRA_OPERATOR_TOKEN;
      const res = await fetch(`${API_BASE}/api/dashboard/snapshot`, { headers });
      if (res.ok) render(await res.json());
    } catch (_) {}
  }

  function start() {
    refresh();
    try {
      const es = new EventSource(`${API_BASE}/api/events`);
      ["new_message", "ack", "read", "device_status"].forEach((evt) => es.addEventListener(evt, refresh));
    } catch (_) {}
    setInterval(refresh, 4000);
  }

  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start);
  else start();
})();
