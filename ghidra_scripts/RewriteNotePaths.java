// Rewrites note paths in every comment of the current program.
// Usage (headless): -postScript RewriteNotePaths.java <regex> <replacement>
// Example: 'docs/re/(protocol|vc30f)\.md' 'docs/re/R02_3.00.06_240523/$1.md'
//@category FOSSRing
import ghidra.app.script.GhidraScript;
import ghidra.program.model.address.Address;
import ghidra.program.model.address.AddressIterator;
import ghidra.program.model.listing.CodeUnit;
import ghidra.program.model.listing.Listing;
import java.util.regex.Pattern;

public class RewriteNotePaths extends GhidraScript {
    private static final int[] TYPES = {
        CodeUnit.PLATE_COMMENT, CodeUnit.PRE_COMMENT, CodeUnit.POST_COMMENT,
        CodeUnit.EOL_COMMENT, CodeUnit.REPEATABLE_COMMENT };

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length != 2) {
            throw new IllegalArgumentException("usage: RewriteNotePaths.java <regex> <replacement>");
        }
        Pattern pattern = Pattern.compile(args[0]);
        Listing listing = currentProgram.getListing();
        int changed = 0;
        for (int type : TYPES) {
            AddressIterator it = listing.getCommentAddressIterator(type, currentProgram.getMemory(), true);
            while (it.hasNext()) {
                Address addr = it.next();
                String old = listing.getComment(type, addr);
                if (old == null) {
                    continue;
                }
                String updated = pattern.matcher(old).replaceAll(args[1]);
                if (!updated.equals(old)) {
                    listing.setComment(addr, type, updated);
                    changed++;
                }
            }
        }
        println("RewriteNotePaths: " + changed + " comments changed");
    }
}
