// Test fixture for ghidra-project.bats: prints how many functions have no stored
// signature (source DEFAULT, so the decompiler infers their parameters) and how
// many carry an imported "undefined NAME(void)", which locks out that inference,
// and lists the unstored ones by name.
//@category FOSSRing.Tests
import ghidra.app.script.GhidraScript;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.SourceType;

public class SignatureSources extends GhidraScript {
    @Override
    public void run() throws Exception {
        int unstored = 0;
        int lockedEmpty = 0;
        StringBuilder names = new StringBuilder();
        for (Function f : currentProgram.getFunctionManager().getFunctions(true)) {
            if (f.getSignatureSource() == SourceType.DEFAULT) {
                unstored++;
                names.append(' ').append(f.getName());
            } else if (f.getPrototypeString(false, false).equals("undefined " + f.getName() + "(void)")) {
                lockedEmpty++;
            }
        }
        println("SIGNATURES unstored=" + unstored + " locked_empty=" + lockedEmpty);
        println("UNSTORED" + names);
    }
}
