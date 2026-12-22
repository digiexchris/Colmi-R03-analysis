// Makes Keil switch tables decompile:
//  - flash (the imported image) becomes read-only "FLASH", so the decompiler
//    trusts switch tables in it as constants;
//  - the RAM copy of the image is split per the scatter-load table into
//    RAM_CODE (0x100000-0x103a7b, read-only code) and RAM_DATA
//    (0x103a7c-0x1041df, the initialised RW data, writable);
//  - every inline table after a call to __ARM_common_switch8 (count byte,
//    count+1 offset bytes; target = (table + 1 + 2*offset) & ~1) is turned back into
//    data, its case targets are disassembled, and a jump-table override
//    listing the targets is written for the decompiler (as SwitchOverride does),
//    because it can't bound the table index by itself.
//@category BlueX
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.Function;
import ghidra.program.model.mem.*;
import ghidra.program.model.symbol.*;
import ghidra.program.model.data.ByteDataType;
import ghidra.program.model.data.ArrayDataType;
import ghidra.program.model.pcode.JumpTable;
import java.util.ArrayList;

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

        int sites = 0;
        for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
            if (!f.getName().startsWith("__ARM_common_switch8")) continue;
            for (Reference r : getReferencesTo(f.getEntryPoint())) {
                if (!r.getReferenceType().isCall()) continue;
                Address call = r.getFromAddress();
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
    }
}
