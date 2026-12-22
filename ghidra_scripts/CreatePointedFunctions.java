// Creates functions at Thumb code pointers stored in flash data (callback and
// message-handler tables, which auto-analysis doesn't follow). A 32-bit word
// counts when it is odd (Thumb bit), points into FLASH or RAM_CODE, the target
// isn't inside an existing instruction or defined data, and the target
// disassembles to a plausible function start.
//@category BlueX
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.listing.*;
import ghidra.program.model.mem.MemoryBlock;
import java.math.BigInteger;

public class CreatePointedFunctions extends GhidraScript {
    @Override
    public void run() throws Exception {
        MemoryBlock flash = currentProgram.getMemory().getBlock("FLASH");
        var tmode = currentProgram.getRegister("TMode");
        Listing l = currentProgram.getListing();
        int made = 0;
        for (Address a = flash.getStart(); a.compareTo(flash.getEnd().subtract(3)) < 0; a = a.add(4)) {
            if (l.getInstructionContaining(a) != null) continue;      // literal inside code? skip words in instructions
            long v = getInt(a) & 0xffffffffL;
            if ((v & 1) == 0) continue;
            boolean inFlash = v >= 0x00803000L && v < flash.getEnd().getOffset();
            boolean inRamCode = v >= 0x00100000L && v < 0x00103a7cL;
            if (!inFlash && !inRamCode) continue;
            Address t = toAddr(v & ~1L);
            if (getFunctionAt(t) != null) continue;
            Instruction ins = l.getInstructionContaining(t);
            if (ins != null && !ins.getAddress().equals(t)) continue;  // mid-instruction
            Data d = l.getDefinedDataContaining(t);
            if (d != null) continue;
            if (ins == null) {
                currentProgram.getProgramContext().setValue(tmode, t, t, BigInteger.ONE);
                if (!disassemble(t)) continue;
            }
            if (createFunction(t, null) != null) {
                made++;
            }
        }
        println("functions created from code pointers: " + made);
    }
}
