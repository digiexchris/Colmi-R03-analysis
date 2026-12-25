// Makes armcc (Keil) switch8 tables decompile: every inline table after a
// call to __ARM_common_switch8 (count byte, count+1 offset bytes; target =
// (table + 1 + 2*offset) & ~1) is turned back into data, its case targets are
// disassembled, and a jump-table override listing the targets is written for
// the decompiler (as SwitchOverride does), because it can't bound the table
// index by itself.
//
// The tables must sit in a read-only block so the decompiler trusts them.
//
// Argument (optional): the helper's address in hex. When given, a function
// named __ARM_common_switch8 is created there (or the existing one renamed);
// otherwise every function whose name starts with __ARM_common_switch8 is used.
// Tables it fixed before are left alone, so it can be run again after new
// functions are found.
// Runs analysis on the newly disassembled case targets before it returns.
//@category ARM
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.*;
import ghidra.program.model.data.ByteDataType;
import ghidra.program.model.data.ArrayDataType;
import ghidra.program.model.pcode.JumpTable;
import java.util.ArrayList;

public class FixArmccSwitch8 extends GhidraScript {
    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length > 0) {
            Address h = toAddr(Long.parseLong(args[0].replace("0x", ""), 16));
            Function hf = getFunctionAt(h);
            if (hf == null) {
                disassemble(h);
                hf = createFunction(h, "__ARM_common_switch8");
            } else if (!hf.getName().startsWith("__ARM_common_switch8")) {
                hf.setName("__ARM_common_switch8", SourceType.USER_DEFINED);
            }
        }
        int sites = 0;
        for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
            if (!f.getName().startsWith("__ARM_common_switch8")) continue;
            for (Reference r : getReferencesTo(f.getEntryPoint())) {
                if (!r.getReferenceType().isCall()) continue;
                Address call = r.getFromAddress();
                if (isFixed(call)) continue;
                Address table = call.add(4);
                int count = getByte(table) & 0xff;
                int len = count + 2;                    // count byte + count offsets + default
                Address end = table.add(len + (len & 1) - 1);
                clearListing(table, end);
                createData(table, new ArrayDataType(ByteDataType.dataType, len, 1));
                setEOLComment(table, "switch8 table: " + count + " cases + default; target = (table+1+2*off) & ~1");
                ArrayList<Address> targets = new ArrayList<>();
                for (int i = 0; i <= count; i++) {
                    // table + 1 + 2*off has the Thumb bit set; the code is at the even address
                    Address odd = table.add(1 + 2L * (getByte(table.add(1 + i)) & 0xff));
                    Address t = odd.subtract(1);
                    if (getInstructionAt(odd) != null) clearListing(odd, odd.add(1));
                    if (getInstructionAt(t) == null) disassemble(t);
                    currentProgram.getReferenceManager().addMemoryReference(call, t,
                        RefType.COMPUTED_JUMP, SourceType.ANALYSIS, 0);
                    targets.add(t);
                }
                // The decompiler labels cases by 2*offset; map each back to its index.
                java.util.TreeMap<Integer, StringBuilder> byLabel = new java.util.TreeMap<>();
                for (int i = 0; i <= count; i++) {
                    int lbl = 2 * (getByte(table.add(1 + i)) & 0xff);
                    byLabel.computeIfAbsent(lbl, k -> new StringBuilder())
                        .append(byLabel.get(lbl) == null || byLabel.get(lbl).length() == 0 ? "" : ",")
                        .append(i == count ? "default" : Integer.toString(i));
                }
                StringBuilder c = new StringBuilder("switch8 on r3 (index into " + count + " cases): ");
                byLabel.forEach((k, v) -> c.append(String.format("case 0x%x = index %s; ", k, v)));
                setPreComment(call, c.toString());
                Function owner = getFunctionContaining(call);
                if (owner != null) {
                    new JumpTable(call, targets, true, 0).writeOverride(owner);
                }
                sites++;
            }
        }
        println("switch8 sites fixed: " + sites);
        analyzeChanges(currentProgram);
    }

    /** A table this script has fixed has computed jumps from its call to the case targets. */
    private boolean isFixed(Address call) {
        for (Reference r : getReferencesFrom(call)) {
            if (r.getReferenceType() == RefType.COMPUTED_JUMP) return true;
        }
        return false;
    }
}
