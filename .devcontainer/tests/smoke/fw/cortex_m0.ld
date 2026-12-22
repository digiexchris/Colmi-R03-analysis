/* Smoke-test linker script for the RF03 memory map, taken from the BlueX SDK
 * scatter file: flash is mapped at 0x00800000 and the application image starts
 * at offset 0x3000; RAM runs from 0x00100000 up to the BLE exchange memory at
 * 0x00128000. This only proves the toolchains link; it is not the firmware layout. */
MEMORY
{
    FLASH (rx)  : ORIGIN = 0x00803000, LENGTH = 512K - 0x3000
    RAM   (rwx) : ORIGIN = 0x00100000, LENGTH = 0x28000
}

ENTRY(Reset_Handler)

SECTIONS
{
    .text : {
        KEEP(*(.vectors))
        *(.text*)
        *(.rodata*)
    } > FLASH
    .data : { *(.data*) } > RAM AT > FLASH
    .bss (NOLOAD) : { *(.bss*) *(COMMON) } > RAM
    __stack_top = ORIGIN(RAM) + LENGTH(RAM);
    /DISCARD/ : { *(.ARM.exidx*) *(.ARM.extab*) }
}
