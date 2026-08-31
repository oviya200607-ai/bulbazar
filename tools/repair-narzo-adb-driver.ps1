$ErrorActionPreference = 'Stop'

$deviceInstanceId = 'USB\VID_22D9&PID_2765&MI_01\7&295D453A&3&0001'
$adbInterfaceGuid = '{F72FE0D4-CBCB-407D-8814-9ED673D0DD6B}'
$deviceRegistryPath = "HKLM:\SYSTEM\CurrentControlSet\Enum\$deviceInstanceId\Device Parameters"

$device = Get-PnpDevice -InstanceId $deviceInstanceId -ErrorAction Stop
if ($device.FriendlyName -ne 'ADB Interface') {
    throw "Refusing to modify unexpected device: $($device.FriendlyName)"
}

$service = Get-PnpDeviceProperty -InstanceId $deviceInstanceId -KeyName 'DEVPKEY_Device_Service'
if ($service.Data -ne 'WINUSB') {
    throw "Refusing to modify non-WinUSB device service: $($service.Data)"
}

New-ItemProperty `
    -LiteralPath $deviceRegistryPath `
    -Name 'DeviceInterfaceGUIDs' `
    -PropertyType MultiString `
    -Value @($adbInterfaceGuid) `
    -Force | Out-Null

pnputil.exe /restart-device $deviceInstanceId
if ($LASTEXITCODE -ne 0) {
    throw "Windows could not restart the Narzo ADB interface (pnputil exit $LASTEXITCODE)"
}

Write-Output "Narzo ADB WinUSB interface repaired: $deviceInstanceId"
