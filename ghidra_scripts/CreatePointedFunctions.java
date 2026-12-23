// Creates functions at Thumb code pointers stored in flash data (callback and
// message-handler tables, which auto-analysis doesn't follow). A 32-bit word
// counts when it is odd (Thumb bit), points into FLASH or RAM_CODE, the target
// isn't inside an existing instruction or defined data, and the target
// disassembles to a plausible function start.
//
// Arguments (optional): BLOCK [LOW HIGH]. With none it scans the RF03 image
// (block FLASH; targets from 0x803000 to the end of FLASH, or in the RAM code
// copy 0x100000-0x103a7c). With a block name it scans that block, and targets
// must fall inside LOW-HIGH (hex), or inside the block when they're left out.
// Runs analysis after each round and repeats until a round finds nothing new.
//@category BlueX
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.*;
import ghidra.program.model.listing.*;
import ghidra.program.model.mem.MemoryBlock;
import java.math.BigInteger;

public class CreatePointedFunctions extends GhidraScript {
    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        boolean rf03 = args.length == 0;
        MemoryBlock flash = currentProgram.getMemory().getBlock(rf03 ? "FLASH" : args[0]);
        if (flash == null) {
            throw new IllegalArgumentException("no memory block " + (rf03 ? "FLASH" : args[0]));
        }
        long lo = rf03 ? 0x00803000L : (args.length >= 3 ? Long.parseLong(args[1].replace("0x", ""), 16) : flash.getStart().getOffset());
        long hi = rf03 ? flash.getEnd().getOffset() : (args.length >= 3 ? Long.parseLong(args[2].replace("0x", ""), 16) : flash.getEnd().getOffset());
        int total = 0;
        int made;
        do {
            made = scan(flash, lo, hi, rf03);
            total += made;
            println("round: functions created from code pointers: " + made);
            analyzeChanges(currentProgram);
        } while (made > 0);
        println("functions created from code pointers: " + total);
    }

    private int scan(MemoryBlock flash, long lo, long hi, boolean rf03) throws Exception {
        var tmode = currentProgram.getRegister("TMode");
        Listing l = currentProgram.getListing();
        int made = 0;
        for (Address a = flash.getStart(); a.compareTo(flash.getEnd().subtract(3)) < 0; a = a.add(4)) {
            if (l.getInstructionContaining(a) != null) continue;      // literal inside code? skip words in instructions
            long v = getInt(a) & 0xffffffffL;
            if ((v & 1) == 0) continue;
            boolean inFlash = v >= lo && v < hi;
            boolean inRamCode = rf03 && v >= 0x00100000L && v < 0x00103a7cL;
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
        return made;
    }
}
