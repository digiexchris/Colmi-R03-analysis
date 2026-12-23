// Carries annotations from an older build of the firmware, in the same
// Ghidra project, to the current program, using the matches written by
// tools/match-functions.
//
// For every match whose old function has a user-defined name:
//   - renames the new function (unless it already has a user-defined name),
//   - copies the old plate comment, prefixed with where it came from,
//   - copies the old function's tags.
// For matches whose bodies are the same ("same" in the match file), it also
// walks both functions instruction by instruction and
//   - copies pre, EOL and post comments,
//   - gives each referenced address the old user-defined label (a global,
//     a table, a string), where the new address has no user label yet.
// Functions whose bodies changed only get the name, the plate comment
// (marked "body changed: recheck") and the tags.
//
// Headless: -postScript ApplyFunctionMatches.java <old program path> <matches.tsv> <old version>
//   e.g. /R02_3.00.06_240523.bin match.tsv 3.00.06
//@category BlueX

import ghidra.app.script.GhidraScript;
import ghidra.framework.model.DomainFile;
import ghidra.program.model.address.Address;
import ghidra.program.model.listing.CodeUnit;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.FunctionTag;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.InstructionIterator;
import ghidra.program.model.listing.Program;
import ghidra.program.model.symbol.Reference;
import ghidra.program.model.symbol.SourceType;
import ghidra.program.model.symbol.Symbol;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public class ApplyFunctionMatches extends GhidraScript {

    private int renamed, plates, comments, labels, skipped;

    @Override
    protected void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length != 3) {
            throw new IllegalArgumentException(
                    "usage: ApplyFunctionMatches.java <old program path> <matches.tsv> <old version>");
        }
        DomainFile df = getProjectRootFolder().getProjectData().getFile(args[0]);
        if (df == null) {
            throw new IllegalArgumentException("no such program in the project: " + args[0]);
        }
        Program old = (Program) df.getReadOnlyDomainObject(this, -1, monitor);
        try {
            List<String> lines = Files.readAllLines(Path.of(args[1]));
            for (String line : lines.subList(1, lines.size())) {
                String[] c = line.split("\t");
                apply(old, Long.parseLong(c[0], 16), Long.parseLong(c[3], 16), c[5].equals("same"), args[2]);
            }
        } finally {
            old.release(this);
        }
        println(String.format("renamed %d, plate comments %d, body comments %d, labels %d, skipped %d",
                renamed, plates, comments, labels, skipped));
    }

    private void apply(Program old, long oldEntry, long newEntry, boolean same, String oldVersion)
            throws Exception {
        Function of = old.getFunctionManager().getFunctionAt(
                old.getAddressFactory().getDefaultAddressSpace().getAddress(oldEntry));
        Function nf = getFunctionAt(toAddr(newEntry));
        if (of == null || nf == null) {
            skipped++;
            return;
        }
        boolean oldNamed = of.getSymbol().getSource() == SourceType.USER_DEFINED;
        if (oldNamed && nf.getSymbol().getSource() != SourceType.USER_DEFINED) {
            nf.setName(of.getName(), SourceType.USER_DEFINED);
            renamed++;
        }
        String oldPlate = of.getComment();
        if (oldPlate != null && nf.getComment() == null) {
            String head = same
                    ? "Same code as R02 " + oldVersion + " " + of.getEntryPoint() + " (comment carried over)."
                    : "Matches R02 " + oldVersion + " " + of.getEntryPoint()
                            + ", but the body changed: recheck before relying on this comment.";
            nf.setComment(head + "\n" + oldPlate);
            plates++;
        }
        for (FunctionTag t : of.getTags()) {
            nf.addTag(t.getName());
        }
        if (!same) {
            return;
        }
        InstructionIterator oi = old.getListing().getInstructions(of.getBody(), true);
        InstructionIterator ni = currentProgram.getListing().getInstructions(nf.getBody(), true);
        while (oi.hasNext() && ni.hasNext()) {
            Instruction o = oi.next();
            Instruction n = ni.next();
            if (!o.getMnemonicString().equals(n.getMnemonicString())) {
                return; // out of step: stop rather than mislabel
            }
            for (int type : new int[] {CodeUnit.PRE_COMMENT, CodeUnit.EOL_COMMENT, CodeUnit.POST_COMMENT}) {
                String oc = o.getComment(type);
                if (oc != null && n.getComment(type) == null) {
                    n.setComment(type, oc);
                    comments++;
                }
            }
            Reference[] ors = o.getReferencesFrom();
            Reference[] nrs = n.getReferencesFrom();
            for (int i = 0; i < Math.min(ors.length, nrs.length); i++) {
                carryLabel(old, ors[i].getToAddress(), nrs[i].getToAddress());
                // a literal-pool load: also carry the label of what the pool word points to
                carryPointedLabel(old, ors[i].getToAddress(), nrs[i].getToAddress());
            }
        }
    }

    private void carryLabel(Program old, Address oa, Address na) throws Exception {
        Symbol os = old.getSymbolTable().getPrimarySymbol(oa);
        if (os == null || os.getSource() != SourceType.USER_DEFINED || os.getSymbolType().toString().equals("Function")) {
            return;
        }
        Symbol ns = currentProgram.getSymbolTable().getPrimarySymbol(na);
        if (ns != null && ns.getSource() == SourceType.USER_DEFINED) {
            return;
        }
        createLabel(na, os.getName(), true, SourceType.USER_DEFINED);
        labels++;
    }

    private void carryPointedLabel(Program old, Address oa, Address na) throws Exception {
        if (!old.getMemory().contains(oa) || !currentProgram.getMemory().contains(na)) {
            return;
        }
        try {
            long ov = old.getMemory().getInt(oa) & 0xffffffffL;
            long nv = currentProgram.getMemory().getInt(na) & 0xffffffffL;
            Address op = old.getAddressFactory().getDefaultAddressSpace().getAddress(ov);
            Address np = toAddr(nv);
            if (old.getMemory().contains(op) && currentProgram.getMemory().contains(np)) {
                carryLabel(old, op, np);
            }
        } catch (Exception e) {
            // not a readable pool word
        }
    }
}
