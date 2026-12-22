// Test fixture for ghidra-project.bats: annotates the smoke firmware the way a
// person would (a rename, a comment, a structure) and adds a byte-mapped block,
// the kind Ghidra's XML importer can't read back.
//@category FOSSRing.Tests
import ghidra.app.script.GhidraScript;
import ghidra.program.model.data.*;
import ghidra.program.model.listing.CommentType;
import ghidra.program.model.listing.Function;
import ghidra.program.model.symbol.SourceType;

public class AnnotateSmoke extends GhidraScript {
    @Override
    public void run() throws Exception {
        Function f = getGlobalFunctions("app_main").get(0);
        f.setName("SMOKE_RunApplication", SourceType.USER_DEFINED);
        currentProgram.getListing().setComment(f.getEntryPoint(), CommentType.PLATE, "Annotated by AnnotateSmoke");
        StructureDataType s = new StructureDataType(new CategoryPath("/smoke"), "SmokeRecord", 0);
        s.add(new DWordDataType(), "day", "days since 2000-01-01");
        s.add(new ByteDataType(), "bpm", null);
        currentProgram.getDataTypeManager().addDataType(s, DataTypeConflictHandler.DEFAULT_HANDLER);
        currentProgram.getMemory().createByteMappedBlock("RAM_MIRROR", toAddr(0x20000000L),
            toAddr(0x00803000L), 0x20, false);
    }
}
