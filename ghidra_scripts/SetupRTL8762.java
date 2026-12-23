// Sets up a Ghidra program for Colmi RY03 firmware (a Realtek SoC whose
// application code is Thumb-1 only, so a Cortex-M0-class core; the exact part
// is unconfirmed).
//
// Import the OTA file as Raw Binary (ARM:LE:32:Cortex) with
//   -loader BinaryLoader -loader-baseAddr 0x824000 -loader-fileOffset 0x50
// so the 0x50-byte Colmi wrapper is skipped and the Realtek image header
// lands at 0x824000, then run this before auto-analysis. It:
//   1. Adds uninitialised blocks for the regions the code refers to: ROM at
//      0x0, data RAM at 0x200000, buffer RAM at 0x280000, the rest of the
//      memory-mapped SPI flash, and peripherals at 0x40000000 (volatile).
//      The ranges come from the address constants in the image, not from a
//      datasheet, so their sizes are approximate.
//   2. Makes the imported image block read-only and executable (it is flash),
//      so the decompiler trusts switch tables in it as constants.
//   3. Labels the image header fields and the entry stub, and marks the
//      application entry point (the stub at 0x824400 jumps to it).
//
// Then run CreatePointedFunctions.java (BLOCK app) and FixArmccSwitch8.java
// 0x83865c (the RY03 3.00.28 switch8 helper) after auto-analysis.
//
// Existing blocks are never overwritten: a block that would overlap
// existing memory is skipped and reported.
//
//@category Realtek

import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.lang.Register;
import ghidra.program.model.mem.Memory;
import ghidra.program.model.mem.MemoryBlock;

import java.math.BigInteger;

public class SetupRTL8762 extends GhidraScript {

    // name, start, size, volatile
    private static final Object[][] BLOCKS = {
        {"rom",        0x00000000L, 0x00060000L, false},
        {"data_ram",   0x00200000L, 0x00020000L, false},
        {"buffer_ram", 0x00280000L, 0x00010000L, false},
        {"flash_low",  0x00800000L, 0x00024000L, false},
        {"flash_high", 0x00841000L, 0x000BF000L, false},
        {"periph",     0x40000000L, 0x00100000L, true},
    };

    private static final Object[][] LABELS = {
        {"IMG_HDR_ctrl",        0x00824000L},
        {"IMG_HDR_image_id",    0x00824004L},
        {"IMG_HDR_payload_len", 0x00824008L},
        {"IMG_HDR_exe_base",    0x0082401cL},
        {"IMG_HDR_load_base",   0x00824020L},
        {"IMG_HDR_hdr_base",    0x00824028L},
        {"APP_EntryStub",       0x00824400L},
    };

    @Override
    protected void run() throws Exception {
        Memory mem = currentProgram.getMemory();
        MemoryBlock image = mem.getBlock(toAddr(0x00824000L));
        image.setWrite(false);
        image.setExecute(true);
        for (Object[] b : BLOCKS) {
            String name = (String) b[0];
            Address start = toAddr((Long) b[1]);
            long size = (Long) b[2];
            Address end = start.add(size - 1);
            if (mem.intersects(start, end)) {
                println("skipped " + name + ": overlaps existing memory");
                continue;
            }
            MemoryBlock blk = mem.createUninitializedBlock(name, start, size, false);
            blk.setRead(true);
            blk.setWrite(!name.startsWith("rom") && !name.startsWith("flash"));
            blk.setExecute(name.startsWith("rom") || name.startsWith("flash"));
            blk.setVolatile((Boolean) b[3]);
            println("added " + name + " at " + start);
        }
        for (Object[] l : LABELS) {
            createLabel(toAddr((Long) l[1]), (String) l[0], true);
        }
        // The stub at 0x824400 loads 0x824665 and branches to it (Thumb).
        long entry = getInt(toAddr(0x824404L)) & 0xffffffffL;
        Address ea = toAddr(entry & ~1L);
        Register tmode = currentProgram.getRegister("TMode");
        for (Address a : new Address[] {toAddr(0x824400L), ea}) {
            currentProgram.getProgramContext().setValue(tmode, a, a, BigInteger.ONE);
            disassemble(a);
            createFunction(a, null);
            currentProgram.getSymbolTable().addExternalEntryPoint(a);
        }
        createLabel(ea, "APP_Entry", true);
        println("entry " + ea);
    }
}
