// Writes one line per function: entry, name, body size, an address-free
// fingerprint of its instructions, and its callees. tools/match-functions
// compares two such files to carry names between firmware versions.
//
// The fingerprint keeps each instruction's mnemonic, registers and small
// immediates (< 0x1000), and replaces addresses and large constants with a
// placeholder, so the same code linked at a different address matches.
//
// Headless: -postScript ExportFunctionFingerprints.java <out.tsv>
//@category BlueX

import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.lang.Register;
import ghidra.program.model.listing.Function;
import ghidra.program.model.listing.Instruction;
import ghidra.program.model.listing.InstructionIterator;
import ghidra.program.model.scalar.Scalar;
import ghidra.program.model.symbol.SourceType;

import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

public class ExportFunctionFingerprints extends GhidraScript {

    @Override
    protected void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: ExportFunctionFingerprints.java <out.tsv>");
        }
        try (PrintWriter out = new PrintWriter(args[0], StandardCharsets.UTF_8)) {
            out.println("entry\tname\tsource\tsize\tninsn\tfingerprint\tcallees");
            for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
                if (monitor.isCancelled()) {
                    break;
                }
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                int n = 0;
                InstructionIterator it = currentProgram.getListing().getInstructions(f.getBody(), true);
                while (it.hasNext()) {
                    Instruction insn = it.next();
                    md.update(normalise(insn).getBytes(StandardCharsets.UTF_8));
                    md.update((byte) '\n');
                    n++;
                }
                List<String> callees = new ArrayList<>();
                for (Function c : f.getCalledFunctions(monitor)) {
                    callees.add(c.getEntryPoint().toString());
                }
                java.util.Collections.sort(callees);
                SourceType src = f.getSymbol().getSource();
                out.printf("%s\t%s\t%s\t%d\t%d\t%s\t%s%n",
                        f.getEntryPoint(), f.getName(), src, f.getBody().getNumAddresses(), n,
                        HexFormat.of().formatHex(md.digest()).substring(0, 24),
                        String.join(",", callees));
            }
        }
    }

    private static String normalise(Instruction insn) {
        StringBuilder sb = new StringBuilder(insn.getMnemonicString());
        for (int i = 0; i < insn.getNumOperands(); i++) {
            sb.append(i == 0 ? ' ' : ',');
            for (Object o : insn.getOpObjects(i)) {
                if (o instanceof Register r) {
                    sb.append(r.getName());
                } else if (o instanceof Scalar s) {
                    long v = s.getUnsignedValue();
                    sb.append(v < 0x1000 ? Long.toHexString(v) : "K");
                } else if (o instanceof Address) {
                    sb.append('A');
                } else {
                    sb.append('?');
                }
                sb.append(' ');
            }
        }
        return sb.toString();
    }
}
