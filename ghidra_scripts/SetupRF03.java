// Sets up a Ghidra program for BlueX RF03 ("Apollo 00") firmware.
//
// Run this right after importing the app image as Raw Binary
// (ARM:LE:32:Cortex), before auto-analysis. It:
//   1. Adds the RF03 memory map from the datasheet: ROM, SRAM and every
//      peripheral block (uninitialised, volatile for peripherals).
//   2. Optionally maps the start of the image into SRAM at 0x00100000
//      (byte-mapped, no copy), since that part runs from RAM.
//   3. Labels useful fixed addresses (BLE exchange memory, ROM data area,
//      pin-mux and voltage registers).
//   4. Labels the 35-entry vector table and creates functions for every
//      handler, using the names from the SDK's startup_apollo00_ble.s.
//   5. Marks the reset handler as an entry point.
//
// Existing blocks are never overwritten: any block that would overlap
// existing memory is skipped and reported.
//
// Install: save in ~/ghidra_scripts/, then Window -> Script Manager,
// refresh, and run "SetupRF03".
//
//@category BlueX
 
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.lang.Register;
import ghidra.program.model.mem.Memory;
import ghidra.program.model.mem.MemoryBlock;
 
import java.math.BigInteger;
import java.util.HashMap;
import java.util.Map;
 
public class SetupRF03 extends GhidraScript {
 
    private static final long SRAM_BASE = 0x00100000L;
    private static final long SRAM_SIZE = 0x34000L;   // 208 KB, to 0x00133FFF
 
    // name, start, size  (from the RF03 datasheet address map)
    private static final Object[][] PERIPHERALS = {
        {"ble_mac_reg", 0x20100000L, 0x10000L},
        {"ble_mdm_reg", 0x20110000L, 0x10000L},
        {"dma_reg",     0x20120000L, 0x1000L},
        {"cache_reg",   0x20121000L, 0x1000L},
        {"timer",       0x20130000L, 0x1000L},
        {"wdt",         0x20131000L, 0x1000L},
        {"sysc_bus",    0x20132000L, 0x1000L},
        {"bus_ptch",    0x20133000L, 0x1000L},
        {"ecc",         0x20134000L, 0x1000L},
        {"uart0",       0x20143000L, 0x1000L},
        {"uart1",       0x20144000L, 0x1000L},
        {"iic0",        0x20145000L, 0x1000L},
        {"iic1",        0x20146000L, 0x1000L},
        {"pwm",         0x20147000L, 0x1000L},
        {"gpio",        0x20148000L, 0x1000L},
        {"sysc_per",    0x20149000L, 0x1000L},
        {"rtc",         0x20200000L, 0x1000L},
        {"sysc_awo",    0x20201000L, 0x1000L},
    };
 
    // Fixed addresses worth naming (datasheet and SDK user_link.txt)
    private static final Object[][] LABELS = {
        {"EM_START",           0x00128000L},  // BLE exchange memory
        {"EM_END",             0x00129dc6L},
        {"ROM_CODE_ZI_BASE",   0x0012f5ccL},  // RAM used by ROM code
        {"RAM_LIMIT",          0x00130000L},
        {"SYSC_IO_EN",         0x20132020L},  // gpio00/01 en, rfif_en, ble_mac_dbg_en
        {"SYSC_FUNC_IO_EN",    0x20132024L},  // func_io_en[21:0]
        {"AWO_VDD_VOLTAGE",    0x20201048L},  // bit 0: CPU voltage after wake-up
    };
 
    // Vector table entry names, in order (startup_apollo00_ble.s)
    private static final String[] VECTORS = {
        "__initial_sp", "Reset_Handler", "NMI_Handler", "HardFault_Handler",
        null, null, null, null, null, null, null,
        "SVC_Handler", null, null, "PendSV_Handler", "SysTick_Handler",
        "WDT_IRQHandler", "BLE_LP_IRQHandler", "BLE_MAC_IRQHandler", "RTC_IRQHandler",
        "EXT_INTR_IRQHandler", "ECC_IRQHandler", "DMAC_IRQHandler", "QSPI_IRQHandler",
        "SPIM0_IRQHandler", "SPIM1_IRQHandler", "SPIS_IRQHandler", "UART0_IRQHandler",
        "UART1_IRQHandler", "IIC0_IRQHandler", "IIC1_IRQHandler", "GPIO_IRQHandler",
        "TIMER_IRQHandler", "SFT_IRQHandler", "PGSPY_IRQHandler",
    };
 
    private Memory mem;
 
    @Override
    public void run() throws Exception {
        mem = currentProgram.getMemory();
 
        // Headless: -preScript SetupRF03.java <imageBase> <ramMirrorLength>
        String[] args = getScriptArgs();
        long imageBase = Long.decode(args.length >= 2 ? args[0] : askString("RF03 setup",
            "Flash address of the vector table (start of the image after the OTA header):",
            "0x00803000"));
        long ramMirror = Long.decode(args.length >= 2 ? args[1] : askString("RF03 setup",
            "Length of the RAM-resident part to map at 0x00100000\n"
                + "(RAM_CODE + RAM_KERNEL + RAM_CODE_2). Enter 0 to skip for now:",
            "0"));
 
        Address vt = toAddr(imageBase);
        MemoryBlock imageBlock = mem.getBlock(vt);
        if (imageBlock == null || !imageBlock.isInitialized()) {
            printerr("No initialised memory at " + vt + ". Import the image first "
                + "(Raw Binary, file offset 0x100, base 0x00803000).");
            return;
        }
 
        // 1. ROM
        addBlock("ROM", 0x00000000L, 0x20000L, true, false, true, false);
 
        // 2. SRAM, optionally with the RAM-resident image part byte-mapped
        if (ramMirror > 0) {
            removeEmptySram();
            addMapped("RAM_CODE", SRAM_BASE, imageBase, ramMirror);
            addBlock("SRAM", SRAM_BASE + ramMirror, SRAM_SIZE - ramMirror,
                true, true, true, false);
        } else {
            addBlock("SRAM", SRAM_BASE, SRAM_SIZE, true, true, true, false);
        }
 
        // 3. Peripherals
        for (Object[] p : PERIPHERALS) {
            String name = (String) p[0];
            long start = (Long) p[1];
            long size = (Long) p[2];
            if (addBlock(name, start, size, true, true, false, true)) {
                createLabel(toAddr(start), name.toUpperCase() + "_BASE", true);
            }
        }
 
        // 4. Fixed labels
        for (Object[] l : LABELS) {
            createLabel(toAddr((Long) l[1]), (String) l[0], true);
        }
 
        // 5. Vector table
        labelVectors(vt);
        if (ramMirror > 0) {
            createLabel(toAddr(SRAM_BASE), "__Vectors_ram", true);
        }
 
        println("RF03 setup done. Now run Analysis -> Auto Analyze.");
    }
 
    // An earlier run created an uninitialised SRAM block at 0x00100000.
    // To map the RAM code there, clear its listing entries and remove it.
    // Only an uninitialised (byte-less) block is removed, so no data is lost.
    private void removeEmptySram() throws Exception {
        MemoryBlock b = mem.getBlock(toAddr(SRAM_BASE));
        if (b == null || b.isMapped() || b.isInitialized()) {
            return;
        }
        println("Removing uninitialised block " + b.getName() + " at "
            + b.getStart() + "-" + b.getEnd() + " to make room for RAM_CODE");
        clearListing(b.getStart(), b.getEnd());
        mem.removeBlock(b, monitor);
    }
 
    private boolean overlaps(long start, long size) {
        Address s = toAddr(start);
        Address e = toAddr(start + size - 1);
        for (MemoryBlock b : mem.getBlocks()) {
            if (b.getStart().compareTo(e) <= 0 && b.getEnd().compareTo(s) >= 0) {
                println("Skipped block at " + s + ": overlaps existing block " + b.getName());
                return true;
            }
        }
        return false;
    }
 
    private boolean addBlock(String name, long start, long size,
            boolean r, boolean w, boolean x, boolean vol) throws Exception {
        if (overlaps(start, size)) {
            return false;
        }
        MemoryBlock b = mem.createUninitializedBlock(name, toAddr(start), size, false);
        b.setRead(r);
        b.setWrite(w);
        b.setExecute(x);
        b.setVolatile(vol);
        println("Added " + name + " at " + b.getStart() + "-" + b.getEnd());
        return true;
    }
 
    private void addMapped(String name, long start, long source, long size) throws Exception {
        if (overlaps(start, size)) {
            return;
        }
        MemoryBlock b = mem.createByteMappedBlock(name, toAddr(start), toAddr(source), size, false);
        b.setRead(true);
        b.setWrite(true);
        b.setExecute(true);
        println("Mapped " + name + " at " + b.getStart() + "-" + b.getEnd()
            + " -> " + toAddr(source));
    }
 
    private void labelVectors(Address vt) throws Exception {
        createLabel(vt, "__Vectors", true);
 
        // Count how often each handler address appears, to spot the default handler
        Map<Long, Integer> counts = new HashMap<>();
        long[] values = new long[VECTORS.length];
        for (int i = 0; i < VECTORS.length; i++) {
            values[i] = getInt(vt.add(i * 4L)) & 0xffffffffL;
            counts.merge(values[i], 1, Integer::sum);
        }
 
        Register tmode = currentProgram.getRegister("TMode");
 
        for (int i = 0; i < VECTORS.length; i++) {
            Address slot = vt.add(i * 4L);
            clearListing(slot, slot.add(3));
            createDWord(slot);
            String name = VECTORS[i];
            long value = values[i];
            if (name == null || value == 0) {
                continue;
            }
            setEOLComment(slot, name);
 
            if (i == 0) {
                createLabel(toAddr(value), "__initial_sp", true);
                continue;
            }
 
            Address target = toAddr(value & ~1L);   // clear Thumb bit
            String fname = counts.get(value) > 2 ? "Default_Handler" : name;
 
            MemoryBlock b = mem.getBlock(target);
            if (b == null) {
                println(name + " -> " + target + " is outside known memory");
                continue;
            }
            if (b.isInitialized() || b.isMapped()) {
                // Only set Thumb mode where nothing is disassembled yet;
                // changing context under an existing instruction throws.
                if (getInstructionAt(target) == null) {
                    if (tmode != null) {
                        try {
                            currentProgram.getProgramContext().setValue(
                                tmode, target, target.add(1), BigInteger.ONE);
                        }
                        catch (Exception e) {
                            println("Could not set TMode at " + target + ": " + e.getMessage());
                        }
                    }
                    disassemble(target);
                }
                if (getFunctionAt(target) == null) {
                    createFunction(target, fname);
                } else {
                    createLabel(target, fname, true);
                }
            } else {
                // Handler in RAM, but the RAM part isn't mapped yet: label only
                createLabel(target, fname, true);
            }
            if (i == 1) {
                addEntryPoint(target);
            }
        }
 
        // The ROM's jump table follows the vector table directly
        createLabel(vt.add(VECTORS.length * 4L), "jump_table_area", true);
    }
}
 