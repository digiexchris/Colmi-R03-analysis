// Writes the current program as Ghidra XML (<name>.xml plus <name>.bytes) under
// <outdir>/<project folder path>/, for tools/ghidra-export, which normalises
// the files and commits nothing itself.
// Headless: -postScript ExportProgramXml.java <outdir>
//@category FOSSRing
import ghidra.app.script.GhidraScript;
import ghidra.app.util.exporter.XmlExporter;
import java.io.File;

public class ExportProgramXml extends GhidraScript {
    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: ExportProgramXml.java <outdir>");
        }
        String folder = currentProgram.getDomainFile().getParent().getPathname();
        File dir = new File(args[0], folder);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            throw new IllegalStateException("cannot create " + dir);
        }
        File out = new File(dir, currentProgram.getDomainFile().getName() + ".xml");
        XmlExporter exporter = new XmlExporter();
        exporter.setOptions(exporter.getOptions(() -> currentProgram));
        if (!exporter.export(out, currentProgram, null, monitor)) {
            throw new IllegalStateException("export failed: " + exporter.getMessageLog());
        }
        println("exported " + currentProgram.getDomainFile().getPathname() + " -> " + out);
    }
}
