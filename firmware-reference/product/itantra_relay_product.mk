# Include from the OEM product makefile.
PRODUCT_PACKAGES += ITantraRelay

PRODUCT_COPY_FILES += \
    vendor/itantra/product/system/etc/permissions/privapp-permissions-itantra.xml:$(TARGET_COPY_OUT_SYSTEM)/etc/permissions/privapp-permissions-itantra.xml \
    vendor/itantra/product/system/etc/default-permissions/default-permissions-itantra.xml:$(TARGET_COPY_OUT_SYSTEM)/etc/default-permissions/default-permissions-itantra.xml
