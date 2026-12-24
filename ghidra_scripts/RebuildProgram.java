// Rebuilds a program from its export: run on a program the XML loader has just
// created from the export's header alone (no markup, and only a one-byte
// placeholder block, which this removes). It builds the
// memory exactly as the sidecar's BLOCK, FILEBYTES, FBORIG and FBRAW lines
// describe it (file-backed and byte-mapped blocks included, which the XML can't
// describe), fills it from the XML's bytes, then loads the rest of the XML into
// it. ApplySidecar.java then restores what the XML leaves out.
// Run by tools/ghidra-project rebuild.
// Headless: -postScript RebuildProgram.java <program.xml> <program.sidecar>
//@category FOSSRing
import ghidra.app.script.GhidraScript;
import ghidra.app.util.xml.ProgramXmlMgr;
import ghidra.app.util.xml.XmlProgramOptions;
import ghidra.app.util.importer.MessageLog;
import ghidra.program.database.mem.FileBytes;
import ghidra.program.model.address.Address;
import ghidra.program.model.address.AddressFactory;
import ghidra.program.model.address.AddressSpace;
import ghidra.program.model.listing.Listing;
import ghidra.program.database.mem.ByteMappingScheme;
import ghidra.program.model.mem.Memory;
import ghidra.program.model.mem.MemoryBlock;
import ghidra.program.model.mem.MemoryBlockType;
import ghidra.util.Msg;
import ghidra.util.xml.XmlUtilities;
import ghidra.xml.XmlElement;
import ghidra.xml.XmlPullParser;
import ghidra.xml.XmlPullParserFactory;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import org.xml.sax.ErrorHandler;
import org.xml.sax.SAXParseException;

public class RebuildProgram extends GhidraScript {

    /** One piece of a block: where it sits in the block and what backs it. */
    record Piece(long offset, long length, String kind) {}

    record Block(String start, long length, String perm, boolean isVolatile, boolean artificial, List<Piece> pieces,
                 String name, String overlay, String sourceName, String comment) {}

    record FileBytesLine(int id, long fileOffset, int size, String sha256, String name) {}

    /** Bytes the XML carries for a range: (overlay space or null, base address) and where they are in the bytes file. */
    record Contents(String overlay, Address base, long length, File file, long fileOffset) {}

    /** The block tools/ghidra-project gives the header-only XML. */
    static final String PLACEHOLDER = "rebuild placeholder";

    private final List<Block> blocks = new ArrayList<>();
    private final List<FileBytesLine> fileBytes = new ArrayList<>();
    private final List<String[]> fborig = new ArrayList<>();
    private final List<String[]> fbraw = new ArrayList<>();
    private final List<Contents> contents = new ArrayList<>();

    @Override
    public void run() throws Exception {
        String[] args = getScriptArgs();
        if (args.length != 2) {
            throw new IllegalArgumentException("usage: RebuildProgram.java <program.xml> <program.sidecar>");
        }
        File xml = new File(args[0]);
        readSidecar(new File(args[1]));
        if (blocks.isEmpty()) {
            throw new IllegalStateException(args[1] + " has no memory layout (BLOCK lines); export the project again");
        }
        // The program was made from the export's header and a one-byte
        // placeholder block (Ghidra won't make a program without memory).
        Memory memory = currentProgram.getMemory();
        MemoryBlock[] made = memory.getBlocks();
        if (made.length != 1 || !made[0].getName().equals(PLACEHOLDER) || made[0].getSize() != 1
                || !memory.getAllFileBytes().isEmpty()) {
            throw new IllegalStateException("expected a program made from the export's header, with only the block \""
                + PLACEHOLDER + "\"");
        }
        memory.removeBlock(made[0], monitor);
        readXmlContents(xml);
        List<FileBytes> files = createFileBytes();
        int created = createBlocks(files);
        int written = writeContents();
        loadMarkup(xml);
        println("rebuilt memory: " + created + " blocks, " + files.size() + " file bytes, " + written
            + " bytes written from the XML");
    }

    // --- reading ----------------------------------------------------------------

    private void readSidecar(File sidecar) throws Exception {
        for (String line : Files.readAllLines(sidecar.toPath(), StandardCharsets.UTF_8)) {
            if (line.startsWith("BLOCK ")) {
                String[] t = line.substring(6).split(" :: ", -1);
                String[] f = t[0].split(" ");
                if (t.length != 5 || f.length != 6) {
                    throw new IllegalArgumentException("bad BLOCK line: " + line);
                }
                List<Piece> pieces = new ArrayList<>();
                for (String p : f[5].split(",")) {
                    int plus = p.indexOf('+');
                    int eq = p.indexOf('=');
                    pieces.add(new Piece(Long.decode(p.substring(0, plus)), Long.decode(p.substring(plus + 1, eq)),
                        p.substring(eq + 1)));
                }
                blocks.add(new Block(f[0], Long.decode(f[1]), f[2], Boolean.parseBoolean(f[3]), Boolean.parseBoolean(f[4]),
                    pieces, text(t[1]), text(t[2]), text(t[3]), text(t[4])));
            } else if (line.startsWith("FILEBYTES ")) {
                String[] t = line.substring(10).split(" :: ", -1);
                String[] f = t[0].split(" ");
                fileBytes.add(new FileBytesLine(Integer.parseInt(f[0]), Long.decode(f[1]), Math.toIntExact(Long.decode(f[2])),
                    f[3], text(t[1])));
            } else if (line.startsWith("FBORIG ")) {
                fborig.add(line.split(" "));
            } else if (line.startsWith("FBRAW ")) {
                fbraw.add(line.split(" "));
            }
        }
        for (int i = 0; i < fileBytes.size(); i++) {
            if (fileBytes.get(i).id() != i) {
                throw new IllegalArgumentException("FILEBYTES lines are not numbered 0.." + (fileBytes.size() - 1));
            }
        }
    }

    /** Undoes ExportSidecar.text(). */
    static String text(String s) {
        if (s.equals("\\N")) {
            return null;
        }
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                out.append(n == 'n' ? '\n' : n == 'r' ? '\r' : n);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** The MEMORY_CONTENTS of every MEMORY_SECTION: which bytes the XML carries, and where. */
    private void readXmlContents(File xml) throws Exception {
        ErrorHandler handler = new ErrorHandler() {
            @Override public void warning(SAXParseException e) { Msg.warn(this, e.getMessage()); }
            @Override public void error(SAXParseException e) throws SAXParseException { throw e; }
            @Override public void fatalError(SAXParseException e) throws SAXParseException { throw e; }
        };
        XmlPullParser parser = XmlPullParserFactory.create(xml, handler, false);
        try {
            String section = null;
            long sectionLength = 0;
            while (parser.hasNext()) {
                XmlElement e = parser.next();
                if (!e.isStart()) {
                    if (e.getName().equals("MEMORY_MAP")) {
                        break;
                    }
                    continue;
                }
                if (e.getName().equals("MEMORY_SECTION")) {
                    section = e.getAttribute("START_ADDR");
                    sectionLength = XmlUtilities.parseLong(e.getAttribute("LENGTH"));
                } else if (e.getName().equals("MEMORY_CONTENTS")) {
                    String start = e.hasAttribute("START_ADDR") ? e.getAttribute("START_ADDR") : section;
                    long length = e.hasAttribute("LENGTH") ? XmlUtilities.parseLong(e.getAttribute("LENGTH")) : sectionLength;
                    String[] where = splitAddress(start);
                    contents.add(new Contents(where[0], baseAddress(where[1]), length,
                        new File(xml.getParentFile(), e.getAttribute("FILE_NAME")),
                        XmlUtilities.parseLong(e.getAttribute("FILE_OFFSET"))));
                }
            }
        } finally {
            parser.dispose();
        }
    }

    /** {overlay space or null, address in the base space} from an XML address. */
    private static String[] splitAddress(String s) {
        int i = s.indexOf("::");
        return i > 0 ? new String[] {s.substring(0, i), s.substring(i + 2)} : new String[] {null, s};
    }

    private Address baseAddress(String s) {
        Address a = currentProgram.getAddressFactory().getAddress(s);
        if (a == null) {
            throw new IllegalArgumentException("cannot parse address " + s);
        }
        return a;
    }

    /** The bytes the XML carries for [base, base+length) in the given overlay (or base space); null where it has none. */
    private byte[] xmlBytes(String overlay, Address base, int length, boolean[] have) throws Exception {
        byte[] out = new byte[length];
        for (Contents c : contents) {
            if (!java.util.Objects.equals(c.overlay(), overlay)
                    || !c.base().getAddressSpace().equals(base.getAddressSpace())) {
                continue;
            }
            long from = Math.max(c.base().getOffset(), base.getOffset());
            long to = Math.min(c.base().getOffset() + c.length(), base.getOffset() + length);
            if (from >= to) {
                continue;
            }
            byte[] b = new byte[(int) (to - from)];
            try (RandomAccessFile f = new RandomAccessFile(c.file(), "r")) {
                f.seek(c.fileOffset() + (from - c.base().getOffset()));
                f.readFully(b);
            }
            int at = (int) (from - base.getOffset());
            System.arraycopy(b, 0, out, at, b.length);
            Arrays.fill(have, at, at + b.length, true);
        }
        return out;
    }

    // --- building -----------------------------------------------------------------

    /** Rebuilds each file bytes: what blocks show comes from the XML, FBORIG undoes later changes, FBRAW fills the rest. */
    private List<FileBytes> createFileBytes() throws Exception {
        List<FileBytes> created = new ArrayList<>();
        for (FileBytesLine fl : fileBytes) {
            byte[] original = new byte[fl.size()];
            boolean[] have = new boolean[fl.size()];
            for (Block b : blocks) {
                for (Piece p : b.pieces()) {
                    String[] k = p.kind().split(":");
                    if (!k[0].equals("file") || Integer.parseInt(k[1]) != fl.id()) {
                        continue;
                    }
                    int from = Math.toIntExact(Long.decode(k[2]));
                    int length = Math.toIntExact(p.length());
                    boolean[] got = new boolean[length];
                    byte[] bytes = xmlBytes(b.overlay(), baseAddress(b.start()).add(p.offset()), length, got);
                    for (int i = 0; i < length; i++) {
                        if (got[i]) {
                            original[from + i] = bytes[i];
                            have[from + i] = true;
                        }
                    }
                }
            }
            for (List<String[]> lines : List.of(fborig, fbraw)) {
                for (String[] l : lines) {
                    if (Integer.parseInt(l[1]) != fl.id()) {
                        continue;
                    }
                    int at = Math.toIntExact(Long.decode(l[2]));
                    byte[] b = HexFormat.of().parseHex(l[3]);
                    System.arraycopy(b, 0, original, at, b.length);
                    Arrays.fill(have, at, at + b.length, true);
                }
            }
            for (int i = 0; i < have.length; i++) {
                if (!have[i]) {
                    throw new IllegalStateException("file bytes " + fl.name() + ": no value for offset 0x" + Integer.toHexString(i));
                }
            }
            String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original));
            if (!sha.equals(fl.sha256())) {
                throw new IllegalStateException("file bytes " + fl.name() + ": rebuilt bytes don't match the recorded SHA-256");
            }
            created.add(currentProgram.getMemory().createFileBytes(fl.name(), fl.fileOffset(), fl.size(),
                new ByteArrayInputStream(original), monitor));
        }
        return created;
    }

    private int createBlocks(List<FileBytes> files) throws Exception {
        Memory memory = currentProgram.getMemory();
        AddressFactory factory = currentProgram.getAddressFactory();
        // Mapped blocks last: their source may be in an overlay another block creates.
        List<Block> ordered = new ArrayList<>(blocks);
        ordered.sort((a, b) -> Boolean.compare(isMapped(a), isMapped(b)));
        for (Block b : ordered) {
            boolean overlay = b.overlay() != null;
            if (overlay && b.pieces().size() != 1) {
                throw new IllegalStateException("overlay block " + b.name() + " has more than one piece; not supported");
            }
            Address start = baseAddress(b.start());
            MemoryBlock block = null;
            for (int i = 0; i < b.pieces().size(); i++) {
                Piece p = b.pieces().get(i);
                String name = b.pieces().size() == 1 ? b.name() : b.name() + ".piece" + i;
                MemoryBlock piece = createPiece(memory, factory, name, start.add(p.offset()), p, overlay, files);
                block = block == null ? piece : memory.join(block, piece);
            }
            if (block.getSize() != b.length()) {
                throw new IllegalStateException("block " + b.name() + " was built with the wrong length");
            }
            if (!block.getName().equals(b.name())) {
                block.setName(b.name());
            }
            if (overlay && !block.getStart().getAddressSpace().getName().equals(b.overlay())) {
                currentProgram.renameOverlaySpace(block.getStart().getAddressSpace().getName(), b.overlay());
            }
            block.setPermissions(b.perm().charAt(0) == 'r', b.perm().charAt(1) == 'w', b.perm().charAt(2) == 'x');
            block.setVolatile(b.isVolatile());
            block.setArtificial(b.artificial());
            block.setSourceName(b.sourceName());
            block.setComment(b.comment());
        }
        return blocks.size();
    }

    private static boolean isMapped(Block b) {
        return b.pieces().stream().anyMatch(p -> p.kind().startsWith("mapped:") || p.kind().startsWith("bitmapped:"));
    }

    private MemoryBlock createPiece(Memory memory, AddressFactory factory, String name, Address start, Piece p,
            boolean overlay, List<FileBytes> files) throws Exception {
        String[] k = p.kind().split(":", 2);
        switch (k[0]) {
            case "file": {
                String[] f = k[1].split(":");
                return memory.createInitializedBlock(name, start, files.get(Integer.parseInt(f[0])), Long.decode(f[1]),
                    p.length(), overlay);
            }
            case "init":
                return memory.createInitializedBlock(name, start, p.length(), (byte) 0, monitor, overlay);
            case "uninit":
                return memory.createUninitializedBlock(name, start, p.length(), overlay);
            case "mapped": {
                int last = k[1].lastIndexOf(':');
                int mid = k[1].lastIndexOf(':', last - 1);
                Address source = factory.getAddress(k[1].substring(0, mid));
                ByteMappingScheme scheme = new ByteMappingScheme(Integer.parseInt(k[1].substring(mid + 1, last)),
                    Integer.parseInt(k[1].substring(last + 1)));
                return memory.createByteMappedBlock(name, start, source, p.length(), scheme, overlay);
            }
            case "bitmapped":
                return memory.createBitMappedBlock(name, start, factory.getAddress(k[1]), p.length(), overlay);
            default:
                throw new IllegalArgumentException("unknown block piece kind: " + p.kind());
        }
    }

    /**
     * Writes the XML's bytes into initialised blocks: all of an "init" block's
     * bytes, and the bytes of a file-backed block that differ from the file (so
     * the program records the same changes as the original). Mapped blocks show
     * their source's bytes, which must equal what the XML has for them.
     */
    private int writeContents() throws Exception {
        Memory memory = currentProgram.getMemory();
        int written = 0;
        for (Contents c : contents) {
            Address start = c.base();
            if (c.overlay() != null) {
                AddressSpace space = currentProgram.getAddressFactory().getAddressSpace(c.overlay());
                if (space == null) {
                    throw new IllegalStateException("the XML has bytes for overlay " + c.overlay() + ", which no block creates");
                }
                start = space.getAddress(c.base().getOffset());
            }
            byte[] want = new byte[Math.toIntExact(c.length())];
            try (RandomAccessFile f = new RandomAccessFile(c.file(), "r")) {
                f.seek(c.fileOffset());
                f.readFully(want);
            }
            byte[] have = new byte[want.length];
            if (memory.getBytes(start, have) != have.length) {
                throw new IllegalStateException("the XML has bytes at " + start + " where the rebuilt memory has none");
            }
            int i = 0;
            while (i < want.length) {
                if (want[i] == have[i]) {
                    i++;
                    continue;
                }
                MemoryBlock block = memory.getBlock(start.add(i));
                if (block.getType() != MemoryBlockType.DEFAULT) {
                    throw new IllegalStateException("mapped block " + block.getName() + " shows different bytes at "
                        + start.add(i) + " than the XML has");
                }
                int j = i;
                while (j < want.length && want[j] != have[j] && memory.getBlock(start.add(j)) == block) {
                    j++;
                }
                memory.setBytes(start.add(i), Arrays.copyOfRange(want, i, j));
                written += j - i;
                i = j;
            }
        }
        return written;
    }

    /**
     * The XML writes an overlay address as overlay::BASE_SPACE:offset, which
     * its own loader can't parse (it drops the overlay and lands in the base
     * space). This rewrites them as overlay::offset, which it parses, into a
     * copy of the XML; the original is returned when there are no overlays.
     */
    private File overlayAddressesParsed(File xml) throws Exception {
        StringBuilder spaces = new StringBuilder();
        for (AddressSpace s : currentProgram.getAddressFactory().getAllAddressSpaces()) {
            if (s.isOverlaySpace()) {
                spaces.append(spaces.length() == 0 ? "" : "|").append(java.util.regex.Pattern.quote(s.getName()));
            }
        }
        if (spaces.length() == 0) {
            return xml;
        }
        String text = Files.readString(xml.toPath(), StandardCharsets.UTF_8);
        java.util.regex.Matcher m = java.util.regex.Pattern
            .compile("\"(" + spaces + ")::[A-Za-z0-9_]+:([0-9a-fA-F]+)\"").matcher(text);
        String fixed = m.replaceAll(r -> java.util.regex.Matcher.quoteReplacement("\"" + r.group(1) + "::" + r.group(2) + "\""));
        File out = new File(xml.getParentFile(), xml.getName() + ".overlays.xml");
        Files.writeString(out.toPath(), fixed, StandardCharsets.UTF_8);
        return out;
    }

    /** Loads everything but memory from the XML, as the XML loader would for a new program. */
    private void loadMarkup(File xml) throws Exception {
        Listing listing = currentProgram.getListing();
        // The loader made a default tree for the empty program; the XML has the real ones.
        for (String tree : listing.getTreeNames()) {
            listing.removeTree(tree);
        }
        XmlProgramOptions options = new XmlProgramOptions();
        options.setAddToProgram(true);
        options.setMemoryBlocks(false);
        options.setMemoryContents(false);
        options.setInstructions(true);
        options.setData(true);
        options.setSymbols(true);
        options.setEquates(true);
        options.setComments(true);
        options.setProperties(true);
        options.setBookmarks(true);
        options.setTrees(true);
        options.setReferences(true);
        options.setFunctions(true);
        options.setRegisters(true);
        options.setRelocationTable(true);
        options.setEntryPoints(true);
        options.setExternalLibraries(true);
        options.setOverwriteBookmarkConflicts(true);
        options.setOverwriteDataConflicts(true);
        options.setOverwritePropertyConflicts(true);
        options.setOverwriteReferenceConflicts(true);
        options.setOverwriteSymbolConflicts(true);
        File source = overlayAddressesParsed(xml);
        try {
            MessageLog log = new ProgramXmlMgr(source).read(currentProgram, monitor, options);
            if (log.hasMessages()) {
                println("XML loader messages:\n" + log);
            }
        } finally {
            if (!source.equals(xml)) {
                Files.delete(source.toPath());
            }
        }
    }
}
