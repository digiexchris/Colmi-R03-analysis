// Makes Keil switch tables decompile:
//  - flash (the imported image) becomes read-only "FLASH", so the decompiler
//    trusts switch tables in it as constants;
//  - the RAM copy of the image is split per the scatter-load table into
//    RAM_CODE (0x100000-0x103a7b, read-only code) and RAM_DATA
//    (0x103a7c-0x1041df, the initialised RW data, writable);
//  - then FixArmccSwitch8.java rebuilds every __ARM_common_switch8 table
//    (see that script).
//@category BlueX
import ghidra.app.script.GhidraScript;
import ghidra.program.model.mem.*;

public class FixRF03Switches extends GhidraScript {
    @Override
    public void run() throws Exception {
        Memory mem = currentProgram.getMemory();
        MemoryBlock flash = mem.getBlock(toAddr(0x00803000L));
        flash.setName("FLASH");
        flash.setWrite(false);
        flash.setExecute(true);

        MemoryBlock rc = mem.getBlock(toAddr(0x00100000L));
        if (rc != null && rc.isMapped() && rc.getSize() == 0x41e0) {
            clearListing(rc.getStart(), rc.getEnd());
            mem.removeBlock(rc, monitor);
            MemoryBlock code = mem.createByteMappedBlock("RAM_CODE", toAddr(0x00100000L), toAddr(0x00803000L), 0x3a7c, false);
            code.setRead(true); code.setWrite(false); code.setExecute(true);
            MemoryBlock data = mem.createByteMappedBlock("RAM_DATA", toAddr(0x00103a7cL), toAddr(0x00806a7cL), 0x764, false);
            data.setRead(true); data.setWrite(true); data.setExecute(false);
            println("RAM split into RAM_CODE and RAM_DATA");
        }

        runScript("FixArmccSwitch8.java");
    }
}
