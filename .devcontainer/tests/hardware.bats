#!/usr/bin/env bats
# Hardware checks for the dev image: every probe and phone plugged into the
# host must be usable from inside the container. A test skips when its device
# isn't plugged in. Run: ./dev test hardware (then unplug, replug, run again).

# Prints one sysfs path per USB interface whose name contains CMSIS-DAP and
# whose class matches $1 (03 = HID, i.e. CMSIS-DAP v1; ff = vendor, v2).
cmsis_dap_interfaces() {
    local class=$1 intf
    for intf in /sys/bus/usb/devices/*:*; do
        [[ -r $intf/interface && -r $intf/bInterfaceClass ]] || continue
        [[ $(<"$intf/interface") == *CMSIS-DAP* ]] || continue
        [[ $(<"$intf/bInterfaceClass") == "$class" ]] && echo "$intf"
    done
    return 0
}

count() { "$@" | grep -c . || true; }

@test "USB devices are visible in the container" {
    run lsusb
    [ "$status" -eq 0 ]
    [ -n "$output" ]
}

@test "pyOCD sees every CMSIS-DAP probe (v1 and v2)" {
    local want=$(( $(count cmsis_dap_interfaces 03) + $(count cmsis_dap_interfaces ff) ))
    [ "$want" -gt 0 ] || skip "no CMSIS-DAP probe plugged in"
    run pyocd list
    echo "$output"
    [ "$status" -eq 0 ]
    local got
    got=$(grep -ciE 'cmsis-dap|debug ?probe|picoprobe' <<<"$output" || true)
    [ "$got" -ge "$want" ]
}

@test "OpenOCD opens a CMSIS-DAP probe over libusb" {
    local n=$(( $(count cmsis_dap_interfaces 03) + $(count cmsis_dap_interfaces ff) ))
    [ "$n" -gt 0 ] || skip "no CMSIS-DAP probe plugged in"
    run timeout 20 openocd -f interface/cmsis-dap.cfg -c "transport select swd" \
        -c "adapter speed 1000" -c init -c shutdown
    echo "$output"
    [[ "$output" == *"CMSIS-DAP: FW Version"* ]]
}

@test "probe-rs sees every CMSIS-DAP v2 probe" {
    local want
    want=$(count cmsis_dap_interfaces ff)
    [ "$want" -gt 0 ] || skip "no CMSIS-DAP v2 probe plugged in"
    run probe-rs list
    echo "$output"
    [ "$status" -eq 0 ]
    local got
    got=$(grep -cE '^\[[0-9]+\]' <<<"$output" || true)
    [ "$got" -ge "$want" ]
}

@test "adb sees a plugged-in phone" {
    local intf found=0
    for intf in /sys/bus/usb/devices/*:*; do
        [[ -r $intf/bInterfaceClass ]] || continue
        [[ $(<"$intf/bInterfaceClass")/$(<"$intf/bInterfaceSubClass")/$(<"$intf/bInterfaceProtocol") == ff/42/01 ]] && found=1
    done
    [ "$found" -eq 1 ] || skip "no phone with USB debugging plugged in"
    run adb devices
    echo "$output"
    adb kill-server >/dev/null 2>&1 || true
    [ "$status" -eq 0 ]
    # Any state counts as seen; 'unauthorized' means accept the prompt on the phone.
    grep -qE $'\t(device|unauthorized)$' <<<"$output"
}
