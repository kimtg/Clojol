package cljl;

import cljl.lang.*;
import clojure.lang.BigInt;
import java.io.*;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.*;

/**
 * Clean-room implementation of clojure.pprint:
 * - ColumnWriter & XP-algorithm PrettyWriter (logical blocks, conditional newlines, indent, tabs, miser mode)
 * - Complete ANSI Common Lisp cl-format engine (~A, ~S, ~W, ~D/~B/~O/~X/~R, ~F, ~E, ~G, ~$, ~C, ~P, ~%, ~&, ~|, ~~, ~T, ~_, ~I, ~*, ~?, ~(...), ~[...], ~{...}, ~<...>, ~^, ~/.../)
 * - simple-dispatch, code-dispatch, write, pprint, print-table, formatter, formatter-out, fresh-line, pp
 */
public final class Pprint {
    private static volatile boolean initialized = false;

    public static Var PRINT_RIGHT_MARGIN;
    public static Var PRINT_MISER_WIDTH;
    public static Var PRINT_SUPPRESS_NS;
    public static Var PRINT_PRETTY;
    public static Var PRINT_BASE;
    public static Var PRINT_RADIX;
    public static Var PRINT_LINES;
    public static Var PRINT_PPRINT_DISPATCH;
    public static MultiFn SIMPLE_DISPATCH;
    public static MultiFn CODE_DISPATCH;

    private static final String LINE_SEP = System.lineSeparator();
    private static final ThreadLocal<Integer> CURRENT_PRINT_LEVEL = ThreadLocal.withInitial(() -> 0);

    private Pprint() {}

    public static synchronized void init() {
        if (initialized) return;
        initialized = true;
        Namespace ns = Namespace.findOrCreate("clojure.pprint");

        PRINT_RIGHT_MARGIN = ns.intern(Symbol.intern("*print-right-margin*")).bindRoot(72L).setDynamic();
        PRINT_MISER_WIDTH = ns.intern(Symbol.intern("*print-miser-width*")).bindRoot(40L).setDynamic();
        PRINT_SUPPRESS_NS = ns.intern(Symbol.intern("*print-suppress-namespaces*")).bindRoot(Boolean.FALSE).setDynamic();
        PRINT_PRETTY = ns.intern(Symbol.intern("*print-pretty*")).bindRoot(Boolean.TRUE).setDynamic();
        PRINT_BASE = ns.intern(Symbol.intern("*print-base*")).bindRoot(10L).setDynamic();
        PRINT_RADIX = ns.intern(Symbol.intern("*print-radix*")).bindRoot(Boolean.FALSE).setDynamic();
        PRINT_LINES = ns.intern(Symbol.intern("*print-lines*")).bindRoot(null).setDynamic();

        Fn classDispatch = Fn.of1("pprint-dispatch-fn", obj -> obj == null ? null : obj.getClass());
        SIMPLE_DISPATCH = new MultiFn("simple-dispatch", classDispatch, Keyword.intern("default"));
        SIMPLE_DISPATCH.addMethod(Keyword.intern("default"), Fn.of1("simple-dispatch-default", Pprint::simpleDispatch));

        CODE_DISPATCH = new MultiFn("code-dispatch", classDispatch, Keyword.intern("default"));
        CODE_DISPATCH.addMethod(Keyword.intern("default"), Fn.of1("code-dispatch-default", Pprint::codeDispatch));

        ns.intern("simple-dispatch", SIMPLE_DISPATCH);
        ns.intern("code-dispatch", CODE_DISPATCH);
        PRINT_PPRINT_DISPATCH = ns.intern(Symbol.intern("*print-pprint-dispatch*")).bindRoot(SIMPLE_DISPATCH).setDynamic();

        ns.intern("set-pprint-dispatch", Fn.of1("set-pprint-dispatch", fn -> {
            PRINT_PPRINT_DISPATCH.bindRoot(fn);
            return null;
        }));

        ns.intern("get-pretty-writer", Fn.of1("get-pretty-writer", w -> {
            if (w instanceof PrettyWriter pw) return pw;
            return new PrettyWriter(toWriter(w), getRightMargin(), getMiserWidth());
        }));

        ns.intern("write-out", Fn.of1("write-out", obj -> {
            writeOut(obj);
            return null;
        }));

        ns.intern("fresh-line", Fn.of0("fresh-line", () -> {
            freshLine(currentWriter());
            return null;
        }));

        ns.intern("pprint-newline", Fn.of1("pprint-newline", kind -> {
            Writer w = currentWriter();
            if (w instanceof PrettyWriter pw) {
                pw.newline(parseNewlineKind(kind));
            } else if (Keyword.intern("mandatory").equals(kind) || Keyword.intern("literal").equals(kind)) {
                writeStr(w, LINE_SEP);
            }
            return null;
        }));

        ns.intern("pprint-indent", Fn.of2("pprint-indent", (relTo, n) -> {
            Writer w = currentWriter();
            if (w instanceof PrettyWriter pw) {
                boolean relCurrent = Keyword.intern("current").equals(relTo);
                pw.indent(relCurrent, (int) Numbers.toLong(n));
            }
            return null;
        }));

        ns.intern("pprint-tab", Fn.of3("pprint-tab", (kind, colnum, colinc) -> {
            Writer w = currentWriter();
            int cn = (int) Numbers.toLong(colnum);
            int ci = (int) Numbers.toLong(colinc);
            if (w instanceof PrettyWriter pw) {
                pw.tab(parseTabKind(kind), cn, ci);
            } else {
                writeTabDirect(w, parseTabKind(kind), cn, ci);
            }
            return null;
        }));

        ns.intern("pprint-logical-block*", Fn.ofVarargs("pprint-logical-block*", args -> {
            String prefix = args.length > 0 && args[0] != null ? args[0].toString() : null;
            String perLinePrefix = args.length > 1 && args[1] != null ? args[1].toString() : null;
            String suffix = args.length > 2 && args[2] != null ? args[2].toString() : null;
            Fn bodyFn = (Fn) args[3];
            Writer w = currentWriter();
            if (w instanceof PrettyWriter pw) {
                pw.startBlock(prefix, perLinePrefix, suffix);
                try {
                    return bodyFn.invoke();
                } finally {
                    pw.endBlock();
                }
            } else {
                PrettyWriter pw = new PrettyWriter(w, getRightMargin(), getMiserWidth());
                Var.pushThreadBindings(Map.of(RT.OUT, pw));
                try {
                    pw.startBlock(prefix, perLinePrefix, suffix);
                    try {
                        return bodyFn.invoke();
                    } finally {
                        pw.endBlock();
                    }
                } finally {
                    pw.flushBufferOnly();
                    Var.popThreadBindings();
                }
            }
        }));

        ns.internMacro("pprint-logical-block", Fn.ofVarargs("pprint-logical-block", args -> {
            List<Object> opts = new ArrayList<>();
            int bodyStart = 0;
            if (args.length > 0 && args[0] instanceof PersistentVector optVec) {
                for (int i = 0; i < optVec.count(); i++) opts.add(optVec.nth(i));
                bodyStart = 1;
            } else {
                while (bodyStart + 1 < args.length && args[bodyStart] instanceof Keyword) {
                    opts.add(args[bodyStart]);
                    opts.add(args[bodyStart + 1]);
                    bodyStart += 2;
                }
            }
            Object prefix = null, perLinePrefix = null, suffix = null;
            for (int i = 0; i + 1 < opts.size(); i += 2) {
                Object k = opts.get(i);
                if (Keyword.intern("prefix").equals(k)) prefix = opts.get(i + 1);
                else if (Keyword.intern("per-line-prefix").equals(k)) perLinePrefix = opts.get(i + 1);
                else if (Keyword.intern("suffix").equals(k)) suffix = opts.get(i + 1);
            }
            List<Object> fnBody = new ArrayList<>();
            fnBody.add(Symbol.intern("fn*"));
            fnBody.add(PersistentVector.EMPTY);
            for (int i = bodyStart; i < args.length; i++) fnBody.add(args[i]);
            return PersistentList.createFromArray(
                    Symbol.intern("clojure.pprint", "pprint-logical-block*"),
                    prefix, perLinePrefix, suffix,
                    PersistentList.create(fnBody));
        }));

        ns.internMacro("with-pprint-dispatch", Fn.ofVarargs("with-pprint-dispatch", args -> {
            List<Object> body = new ArrayList<>();
            body.add(Symbol.intern("binding"));
            body.add(PersistentVector.createOwning(Symbol.intern("clojure.pprint", "*print-pprint-dispatch*"), args[0]));
            for (int i = 1; i < args.length; i++) body.add(args[i]);
            return PersistentList.create(body);
        }));

        ns.intern("write", Fn.ofVarargs("write", Pprint::writeFn));

        ns.intern("pprint", Fn.of12("pprint",
                obj -> { pprintImpl(obj, currentWriter()); return null; },
                (obj, writer) -> { pprintImpl(obj, toWriter(writer)); return null; }));

        ns.internMacro("pp", Fn.of0("pp", () ->
                PersistentList.createFromArray(Symbol.intern("clojure.pprint", "pprint"), Symbol.intern("clojure.core", "*1"))));

        ns.intern("print-table", Fn.of12("print-table",
                rows -> { printTableImpl(null, rows); return null; },
                (ks, rows) -> { printTableImpl(ks, rows); return null; }));

        ns.intern("cl-format", Fn.ofVarargs("cl-format", Pprint::clFormatFn));

        ns.internMacro("formatter", Fn.of1("formatter", fmt ->
                PersistentList.createFromArray(Symbol.intern("clojure.pprint", "compile-format*"), fmt, Boolean.FALSE)));

        ns.internMacro("formatter-out", Fn.of1("formatter-out", fmt ->
                PersistentList.createFromArray(Symbol.intern("clojure.pprint", "compile-format*"), fmt, Boolean.TRUE)));

        ns.intern("compile-format*", Fn.of2("compile-format*", (fmtObj, toOut) -> {
            List<FmtOp> ops = parseFormat(fmtObj.toString());
            if (RT.truthy(toOut)) {
                return Fn.ofVarargs("formatter-out", args -> {
                    executeFormat(Boolean.TRUE, ops, args);
                    return null;
                });
            }
            return Fn.ofVarargs("formatter", args -> {
                Object stream = args.length > 0 ? args[0] : null;
                Object[] rest = args.length > 1 ? Arrays.copyOfRange(args, 1, args.length) : Fn.EMPTY_ARGS;
                return executeFormat(stream, ops, rest);
            });
        }));

        ns.intern("print-length-loop", Fn.ofVarargs("print-length-loop", args -> null));
    }

    // ========================================================================
    // Helpers for Writers & Options
    // ========================================================================

    private static Writer currentWriter() {
        Object o = RT.OUT.deref();
        if (o instanceof Writer w) return w;
        return StdLib.outWriter();
    }

    private static Writer toWriter(Object o) {
        if (o == null || Boolean.TRUE.equals(o)) return currentWriter();
        if (o instanceof Writer w) return w;
        return new OutputStreamWriter(System.out);
    }

    private static int getRightMargin() {
        Object rm = PRINT_RIGHT_MARGIN.deref();
        return rm instanceof Number n ? n.intValue() : Integer.MAX_VALUE;
    }

    private static Integer getMiserWidth() {
        Object mw = PRINT_MISER_WIDTH.deref();
        return mw instanceof Number n ? Integer.valueOf(n.intValue()) : null;
    }

    private static void writeStr(Writer w, String s) {
        try {
            w.write(s);
        } catch (IOException e) {
            throw RT.sneakyThrow(e);
        }
    }

    private static void freshLine(Writer w) {
        if (w instanceof PrettyWriter pw) {
            pw.freshLine();
        } else if (w instanceof ColumnWriter cw) {
            if (cw.getColumn() != 0) writeStr(cw, LINE_SEP);
        } else {
            writeStr(w, LINE_SEP);
        }
    }

    private static void writeTabDirect(Writer w, TabKind kind, int colnum, int colinc) {
        int cur = (w instanceof ColumnWriter cw) ? cw.getColumn() : 0;
        int spaces = computeTabSpaces(kind, colnum, colinc, cur, 0);
        if (spaces > 0) writeStr(w, " ".repeat(spaces));
    }

    private static int computeTabSpaces(TabKind kind, int colnum, int colinc, int curCol, int sectionStart) {
        boolean relative = (kind == TabKind.LINE_RELATIVE || kind == TabKind.SECTION_RELATIVE);
        int origin = (kind == TabKind.SECTION || kind == TabKind.SECTION_RELATIVE) ? sectionStart : 0;
        int relCur = curCol - origin;
        if (relative) {
            int col = relCur + colnum;
            if (colinc > 0) {
                int rem = col % colinc;
                if (rem != 0) col += (colinc - rem);
            }
            return Math.max(0, col - relCur);
        } else {
            if (relCur < colnum) return colnum - relCur;
            if (colinc <= 0) return 0;
            return colinc - ((relCur - colnum) % colinc);
        }
    }

    // ========================================================================
    // ColumnWriter (tracks column/line, derefable {:base underlying})
    // ========================================================================

    public static final class ColumnWriter extends Writer implements IDeref {
        private final Writer base;
        private final int maxColumns;
        private int col = 0;
        private int line = 0;
        private final Atom stateAtom;

        public ColumnWriter(Writer base, int maxColumns) {
            this.base = base;
            this.maxColumns = maxColumns;
            this.stateAtom = new Atom(PersistentHashMap.EMPTY
                    .assoc(Keyword.intern("base"), base)
                    .assoc(Keyword.intern("max"), (long) maxColumns));
        }

        public Writer getBase() { return base; }
        public int getColumn() { return col; }
        public int getLine() { return line; }
        public int getMaxColumns() { return maxColumns; }

        @Override
        public Object deref() {
            return stateAtom;
        }

        @Override
        public void write(char[] cbuf, int off, int len) throws IOException {
            base.write(cbuf, off, len);
            for (int i = off; i < off + len; i++) {
                char c = cbuf[i];
                if (c == '\n') {
                    col = 0;
                    line++;
                } else if (c != '\r') {
                    col++;
                }
            }
        }

        @Override
        public void write(String str, int off, int len) throws IOException {
            base.write(str, off, len);
            for (int i = off; i < off + len; i++) {
                char c = str.charAt(i);
                if (c == '\n') {
                    col = 0;
                    line++;
                } else if (c != '\r') {
                    col++;
                }
            }
        }

        @Override
        public void flush() throws IOException {
            base.flush();
        }

        @Override
        public void close() throws IOException {
            base.close();
        }
    }

    // ========================================================================
    // PrettyWriter (XP Algorithm)
    // ========================================================================

    enum NewlineKind { LINEAR, FILL, MISER, MANDATORY, LITERAL }
    enum TabKind { LINE, SECTION, LINE_RELATIVE, SECTION_RELATIVE }

    private static NewlineKind parseNewlineKind(Object k) {
        if (Keyword.intern("fill").equals(k)) return NewlineKind.FILL;
        if (Keyword.intern("miser").equals(k)) return NewlineKind.MISER;
        if (Keyword.intern("mandatory").equals(k)) return NewlineKind.MANDATORY;
        if (Keyword.intern("literal").equals(k)) return NewlineKind.LITERAL;
        return NewlineKind.LINEAR;
    }

    private static TabKind parseTabKind(Object k) {
        if (Keyword.intern("section").equals(k)) return TabKind.SECTION;
        if (Keyword.intern("line-relative").equals(k)) return TabKind.LINE_RELATIVE;
        if (Keyword.intern("section-relative").equals(k)) return TabKind.SECTION_RELATIVE;
        return TabKind.LINE;
    }

    private sealed interface Tok permits BlobTok, StartBlockTok, EndBlockTok, NewlineTok, IndentTok, TabTok, FreshLineTok {}

    private static final class BlobTok implements Tok {
        final String text;
        final String trailingWs;
        BlobTok(String text, String trailingWs) { this.text = text; this.trailingWs = trailingWs; }
    }
    private static final class StartBlockTok implements Tok {
        final String prefix;
        final String perLinePrefix;
        final String suffix;
        StartBlockTok(String prefix, String perLinePrefix, String suffix) {
            this.prefix = prefix; this.perLinePrefix = perLinePrefix; this.suffix = suffix;
        }
    }
    private static final class EndBlockTok implements Tok {}
    private static final class NewlineTok implements Tok {
        final NewlineKind kind;
        NewlineTok(NewlineKind kind) { this.kind = kind; }
    }
    private static final class IndentTok implements Tok {
        final boolean relativeToCurrent;
        final int offset;
        IndentTok(boolean relativeToCurrent, int offset) { this.relativeToCurrent = relativeToCurrent; this.offset = offset; }
    }
    private static final class TabTok implements Tok {
        final TabKind kind;
        final int colnum, colinc;
        TabTok(TabKind kind, int colnum, int colinc) { this.kind = kind; this.colnum = colnum; this.colinc = colinc; }
    }
    private static final class FreshLineTok implements Tok {}

    private static final class BlockFrame {
        final int startCol;
        final int contentStartCol;
        int indent;
        final String perLinePrefix;
        final String suffix;
        int sectionStart;
        boolean broken = false;

        BlockFrame(int startCol, int contentStartCol, String perLinePrefix, String suffix) {
            this.startCol = startCol;
            this.contentStartCol = contentStartCol;
            this.indent = contentStartCol;
            this.perLinePrefix = perLinePrefix;
            this.suffix = suffix;
            this.sectionStart = contentStartCol;
        }
    }

    public static final class PrettyWriter extends Writer implements IDeref {
        private final ColumnWriter colWriter;
        private final int rightMargin;
        private final Integer miserWidth;
        private final List<Tok> buffer = new ArrayList<>();
        private int openBlocks = 0;
        private final Atom stateAtom;
        private boolean buffering = false;

        public PrettyWriter(Writer base, int rightMargin, Integer miserWidth) {
            this.colWriter = (base instanceof ColumnWriter cw) ? cw : new ColumnWriter(base, rightMargin);
            this.rightMargin = rightMargin;
            this.miserWidth = miserWidth;
            this.stateAtom = new Atom(PersistentHashMap.EMPTY
                    .assoc(Keyword.intern("base"), this.colWriter));
        }

        public ColumnWriter getColumnWriter() { return colWriter; }
        public int getColumn() {
            flushBufferOnly();
            return colWriter.getColumn();
        }

        @Override
        public Object deref() {
            return stateAtom;
        }

        public void startBlock(String prefix, String perLinePrefix, String suffix) {
            buffering = true;
            openBlocks++;
            buffer.add(new StartBlockTok(prefix, perLinePrefix, suffix));
        }

        public void endBlock() {
            if (openBlocks > 0) {
                openBlocks--;
                buffer.add(new EndBlockTok());
                if (openBlocks == 0) {
                    flushBufferOnly();
                }
            }
        }

        public void newline(NewlineKind kind) {
            if (buffering || openBlocks > 0) {
                buffer.add(new NewlineTok(kind));
            } else if (kind == NewlineKind.MANDATORY || kind == NewlineKind.LITERAL) {
                writeDirect(LINE_SEP);
            }
        }

        public void indent(boolean relativeToCurrent, int offset) {
            if (buffering || openBlocks > 0) {
                buffer.add(new IndentTok(relativeToCurrent, offset));
            }
        }

        public void tab(TabKind kind, int colnum, int colinc) {
            if (buffering || openBlocks > 0) {
                buffer.add(new TabTok(kind, colnum, colinc));
            } else {
                writeTabDirect(colWriter, kind, colnum, colinc);
            }
        }

        public void freshLine() {
            if (buffering || openBlocks > 0) {
                buffer.add(new FreshLineTok());
            } else if (colWriter.getColumn() != 0) {
                writeDirect(LINE_SEP);
            }
        }

        @Override
        public void write(char[] cbuf, int off, int len) throws IOException {
            write(new String(cbuf, off, len));
        }

        @Override
        public void write(String s) throws IOException {
            if (s == null || s.isEmpty()) return;
            if (!buffering && openBlocks == 0) {
                colWriter.write(s);
                return;
            }
            // Split on literal newlines so literal \n inside strings/format text becomes LITERAL newline tokens
            int start = 0;
            int n = s.length();
            for (int i = 0; i < n; i++) {
                char c = s.charAt(i);
                if (c == '\n') {
                    int end = (i > start && s.charAt(i - 1) == '\r') ? i - 1 : i;
                    if (end > start) addBlob(s.substring(start, end));
                    buffer.add(new NewlineTok(NewlineKind.LITERAL));
                    start = i + 1;
                }
            }
            if (start < n) {
                addBlob(s.substring(start));
            }
        }

        private void addBlob(String chunk) {
            int end = chunk.length();
            while (end > 0 && chunk.charAt(end - 1) == ' ') end--;
            String text = chunk.substring(0, end);
            String trailing = (end < chunk.length()) ? chunk.substring(end) : null;
            buffer.add(new BlobTok(text, trailing));
        }

        private void writeDirect(String s) {
            try {
                colWriter.write(s);
            } catch (IOException e) {
                throw RT.sneakyThrow(e);
            }
        }

        /** Flushes buffered XP tokens to colWriter WITHOUT calling underlying base.flush(). */
        public void flushBufferOnly() {
            if (buffer.isEmpty()) {
                buffering = false;
                return;
            }
            List<Tok> toks = new ArrayList<>(buffer);
            buffer.clear();
            buffering = false;
            emitTokens(toks);
        }

        @Override
        public void flush() throws IOException {
            flushBufferOnly();
            colWriter.flush();
        }

        @Override
        public void close() throws IOException {
            flush();
            colWriter.close();
        }

        /**
         * Precomputes matching EndBlock indices and renders buffered tokens using the XP algorithm.
         */
        private void emitTokens(List<Tok> toks) {
            int n = toks.size();
            int[] matchEnd = new int[n];
            Arrays.fill(matchEnd, -1);
            Deque<Integer> openIdx = new ArrayDeque<>();
            for (int i = 0; i < n; i++) {
                if (toks.get(i) instanceof StartBlockTok) {
                    openIdx.push(i);
                } else if (toks.get(i) instanceof EndBlockTok && !openIdx.isEmpty()) {
                    matchEnd[openIdx.pop()] = i;
                }
            }

            Deque<BlockFrame> blocks = new ArrayDeque<>();
            Deque<Integer> blockEndIndices = new ArrayDeque<>();
            int curCol = colWriter.getColumn();
            StringBuilder pendingSpaces = new StringBuilder();

            for (int i = 0; i < n; i++) {
                Tok tok = toks.get(i);
                if (tok instanceof BlobTok bt) {
                    if (!bt.text.isEmpty()) {
                        if (pendingSpaces.length() > 0) {
                            writeDirect(pendingSpaces.toString());
                            curCol += pendingSpaces.length();
                            pendingSpaces.setLength(0);
                        }
                        writeDirect(bt.text);
                        curCol += bt.text.length();
                    }
                    if (bt.trailingWs != null && !bt.trailingWs.isEmpty()) {
                        pendingSpaces.append(bt.trailingWs);
                    }
                } else if (tok instanceof StartBlockTok sb) {
                    if (pendingSpaces.length() > 0) {
                        writeDirect(pendingSpaces.toString());
                        curCol += pendingSpaces.length();
                        pendingSpaces.setLength(0);
                    }
                    int startCol = curCol;
                    String pfx = sb.perLinePrefix != null ? sb.perLinePrefix : sb.prefix;
                    if (pfx != null && !pfx.isEmpty()) {
                        writeDirect(pfx);
                        curCol += pfx.length();
                    }
                    int contentStart = curCol;
                    BlockFrame bf = new BlockFrame(startCol, contentStart, sb.perLinePrefix, sb.suffix);
                    blocks.push(bf);
                    int endIdx = matchEnd[i] >= 0 ? matchEnd[i] : n;
                    blockEndIndices.push(endIdx);
                } else if (tok instanceof EndBlockTok) {
                    if (pendingSpaces.length() > 0) {
                        writeDirect(pendingSpaces.toString());
                        curCol += pendingSpaces.length();
                        pendingSpaces.setLength(0);
                    }
                    if (!blocks.isEmpty()) {
                        BlockFrame bf = blocks.pop();
                        blockEndIndices.pop();
                        if (bf.suffix != null && !bf.suffix.isEmpty()) {
                            writeDirect(bf.suffix);
                            curCol += bf.suffix.length();
                        }
                    }
                } else if (tok instanceof IndentTok it) {
                    if (pendingSpaces.length() > 0) {
                        writeDirect(pendingSpaces.toString());
                        curCol += pendingSpaces.length();
                        pendingSpaces.setLength(0);
                    }
                    if (!blocks.isEmpty()) {
                        BlockFrame bf = blocks.peek();
                        if (it.relativeToCurrent) {
                            bf.indent = Math.max(0, curCol + it.offset);
                        } else {
                            bf.indent = Math.max(0, bf.contentStartCol + it.offset);
                        }
                    }
                } else if (tok instanceof TabTok tt) {
                    if (pendingSpaces.length() > 0) {
                        writeDirect(pendingSpaces.toString());
                        curCol += pendingSpaces.length();
                        pendingSpaces.setLength(0);
                    }
                    int secStart = blocks.isEmpty() ? 0 : blocks.peek().sectionStart;
                    int spaces = computeTabSpaces(tt.kind, tt.colnum, tt.colinc, curCol, secStart);
                    if (spaces > 0) {
                        writeDirect(" ".repeat(spaces));
                        curCol += spaces;
                    }
                } else if (tok instanceof FreshLineTok) {
                    if (pendingSpaces.length() > 0) {
                        writeDirect(pendingSpaces.toString());
                        curCol += pendingSpaces.length();
                        pendingSpaces.setLength(0);
                    }
                    if (curCol != 0) {
                        writeDirect(LINE_SEP);
                        curCol = emitIndentAfterNewline(blocks);
                    }
                } else if (tok instanceof NewlineTok nt) {
                    BlockFrame curBlock = blocks.isEmpty() ? null : blocks.peek();
                    int blockEnd = blockEndIndices.isEmpty() ? n : blockEndIndices.peek();
                    boolean shouldBreak;
                    if (nt.kind == NewlineKind.MANDATORY || nt.kind == NewlineKind.LITERAL) {
                        shouldBreak = true;
                    } else if (nt.kind == NewlineKind.MISER) {
                        shouldBreak = curBlock != null && isMiser(curBlock);
                    } else if (nt.kind == NewlineKind.LINEAR) {
                        if (curBlock != null && curBlock.broken) {
                            shouldBreak = true;
                        } else {
                            int remainingLen = measureSpan(toks, i + 1, blockEnd, curCol + pendingSpaces.length(), blocks, true);
                            shouldBreak = (remainingLen < 0) || (curCol + pendingSpaces.length() + remainingLen > rightMargin);
                        }
                    } else { // FILL
                        if (curBlock != null && isMiser(curBlock) && curBlock.broken) {
                            shouldBreak = true;
                        } else {
                            int nextSecEnd = findFillSectionEnd(toks, i + 1, blockEnd);
                            int secLen = measureSpan(toks, i + 1, nextSecEnd, curCol + pendingSpaces.length(), blocks, nextSecEnd == blockEnd);
                            shouldBreak = (secLen < 0) || (curCol + pendingSpaces.length() + secLen > rightMargin);
                        }
                    }

                    if (shouldBreak) {
                        pendingSpaces.setLength(0);
                        writeDirect(LINE_SEP);
                        for (BlockFrame bf : blocks) {
                            bf.broken = true;
                        }
                        if (nt.kind != NewlineKind.LITERAL) {
                            curCol = emitIndentAfterNewline(blocks);
                            if (curBlock != null) curBlock.sectionStart = curCol;
                        } else {
                            curCol = 0;
                            if (curBlock != null) curBlock.sectionStart = 0;
                        }
                    } else {
                        if (pendingSpaces.length() > 0) {
                            writeDirect(pendingSpaces.toString());
                            curCol += pendingSpaces.length();
                            pendingSpaces.setLength(0);
                        }
                    }
                }
            }
            if (pendingSpaces.length() > 0) {
                writeDirect(pendingSpaces.toString());
            }
        }

        private boolean isMiser(BlockFrame bf) {
            return miserWidth != null && (rightMargin - bf.contentStartCol) <= miserWidth.intValue();
        }

        private int emitIndentAfterNewline(Deque<BlockFrame> blocks) {
            if (blocks.isEmpty()) return 0;
            // Collect per-line prefixes from outermost to innermost
            List<BlockFrame> outerToInner = new ArrayList<>(blocks);
            Collections.reverse(outerToInner);
            int curCol = 0;
            BlockFrame innermost = blocks.peek();
            int targetIndent = innermost.indent;
            for (BlockFrame bf : outerToInner) {
                if (bf.perLinePrefix != null && !bf.perLinePrefix.isEmpty()) {
                    if (bf.startCol > curCol) {
                        writeDirect(" ".repeat(bf.startCol - curCol));
                        curCol = bf.startCol;
                    }
                    writeDirect(bf.perLinePrefix);
                    curCol += bf.perLinePrefix.length();
                }
            }
            if (targetIndent > curCol) {
                writeDirect(" ".repeat(targetIndent - curCol));
                curCol = targetIndent;
            }
            return curCol;
        }

        private int findFillSectionEnd(List<Tok> toks, int from, int blockEnd) {
            int depth = 0;
            for (int j = from; j < blockEnd; j++) {
                Tok t = toks.get(j);
                if (t instanceof StartBlockTok) depth++;
                else if (t instanceof EndBlockTok) {
                    if (depth == 0) return j;
                    depth--;
                } else if (depth == 0 && t instanceof NewlineTok) {
                    return j;
                }
            }
            return blockEnd;
        }

        /** Returns single-line character length of toks[from..to), or -1 if a mandatory/literal newline is encountered. */
        private int measureSpan(List<Tok> toks, int from, int to, int startCol, Deque<BlockFrame> blocks, boolean includeTrailing) {
            int len = 0;
            int depth = 0;
            Deque<String> suffixes = new ArrayDeque<>();
            int limit = Math.min(to, toks.size());
            BlockFrame curBlock = blocks.isEmpty() ? null : blocks.peek();
            for (int j = from; j < limit; j++) {
                Tok t = toks.get(j);
                if (t instanceof BlobTok bt) {
                    len += bt.text.length();
                    if (bt.trailingWs != null) {
                        len += bt.trailingWs.length();
                    }
                } else if (t instanceof StartBlockTok sb) {
                    depth++;
                    String pfx = sb.perLinePrefix != null ? sb.perLinePrefix : sb.prefix;
                    if (pfx != null) len += pfx.length();
                    suffixes.push(sb.suffix != null ? sb.suffix : "");
                } else if (t instanceof EndBlockTok) {
                    if (depth == 0) {
                        break;
                    }
                    depth--;
                    if (!suffixes.isEmpty()) len += suffixes.pop().length();
                } else if (t instanceof NewlineTok nt) {
                    if (nt.kind == NewlineKind.MANDATORY || nt.kind == NewlineKind.LITERAL) {
                        return -1;
                    }
                } else if (t instanceof TabTok tt) {
                    int sp = computeTabSpaces(tt.kind, tt.colnum, tt.colinc, startCol + len,
                            curBlock != null ? curBlock.sectionStart : 0);
                    len += sp;
                }
                if (startCol + len > rightMargin + 1) return len;
            }
            if (includeTrailing && depth == 0) {
                Iterator<BlockFrame> it = blocks.iterator();
                for (int j = limit; j < toks.size(); j++) {
                    Tok t = toks.get(j);
                    if (t instanceof EndBlockTok) {
                        if (it.hasNext()) {
                            BlockFrame bf = it.next();
                            if (bf.suffix != null) len += bf.suffix.length();
                        }
                    } else if (t instanceof BlobTok bt) {
                        len += bt.text.length();
                        if (bt.trailingWs != null && !isNextNewline(toks, j + 1)) {
                            len += bt.trailingWs.length();
                        }
                    } else {
                        break;
                    }
                    if (startCol + len > rightMargin + 1) return len;
                }
            }
            return len;
        }

        private static boolean isNextNewline(List<Tok> toks, int idx) {
            return idx < toks.size() && toks.get(idx) instanceof NewlineTok;
        }
    }

    // ========================================================================
    // write, pprint, write-out, simple-dispatch, code-dispatch
    // ========================================================================

    private static Object writeFn(Object[] args) {
        Object obj = args[0];
        Object stream = Boolean.TRUE;
        Map<Var, Object> bindings = new HashMap<>();
        for (int i = 1; i + 1 < args.length; i += 2) {
            Object k = args[i];
            Object v = args[i + 1];
            if (Keyword.intern("stream").equals(k)) stream = v;
            else if (Keyword.intern("pretty").equals(k)) bindings.put(PRINT_PRETTY, v);
            else if (Keyword.intern("right-margin").equals(k)) bindings.put(PRINT_RIGHT_MARGIN, v);
            else if (Keyword.intern("miser-width").equals(k)) bindings.put(PRINT_MISER_WIDTH, v);
            else if (Keyword.intern("base").equals(k)) bindings.put(PRINT_BASE, v);
            else if (Keyword.intern("radix").equals(k)) bindings.put(PRINT_RADIX, v);
            else if (Keyword.intern("readably").equals(k)) bindings.put(RT.PRINT_READABLY, v);
            else if (Keyword.intern("length").equals(k)) bindings.put(RT.PRINT_LENGTH, v);
            else if (Keyword.intern("level").equals(k)) bindings.put(RT.PRINT_LEVEL, v);
            else if (Keyword.intern("lines").equals(k)) bindings.put(PRINT_LINES, v);
            else if (Keyword.intern("suppress-namespaces").equals(k)) bindings.put(PRINT_SUPPRESS_NS, v);
            else if (Keyword.intern("dispatch").equals(k)) bindings.put(PRINT_PPRINT_DISPATCH, v);
        }
        StringWriter sw = (stream == null) ? new StringWriter() : null;
        Writer target = (sw != null) ? sw : toWriter(stream);
        if (!bindings.isEmpty()) Var.pushThreadBindings(bindings);
        try {
            boolean pretty = RT.truthy(PRINT_PRETTY.deref());
            if (pretty) {
                if (target instanceof PrettyWriter pw) {
                    Var.pushThreadBindings(Map.of(RT.OUT, pw));
                    try {
                        writeOut(obj);
                    } finally {
                        Var.popThreadBindings();
                    }
                } else {
                    PrettyWriter pw = new PrettyWriter(target, getRightMargin(), getMiserWidth());
                    Var.pushThreadBindings(Map.of(RT.OUT, pw));
                    try {
                        writeOut(obj);
                    } finally {
                        pw.flushBufferOnly();
                        Var.popThreadBindings();
                    }
                }
            } else {
                writeStr(target, formatAtom(obj, RT.truthy(RT.PRINT_READABLY.deref())));
            }
            return sw != null ? sw.toString() : null;
        } finally {
            if (!bindings.isEmpty()) Var.popThreadBindings();
        }
    }

    private static void pprintImpl(Object obj, Writer target) {
        if (target instanceof PrettyWriter pw) {
            Var.pushThreadBindings(Map.of(RT.OUT, pw));
            try {
                writeOut(obj);
                pw.newline(NewlineKind.LITERAL);
            } finally {
                pw.flushBufferOnly();
                Var.popThreadBindings();
            }
            if (RT.truthy(RT.FLUSH_ON_NEWLINE.deref())) {
                try { pw.flush(); } catch (IOException e) { throw RT.sneakyThrow(e); }
            }
        } else {
            PrettyWriter pw = new PrettyWriter(target, getRightMargin(), getMiserWidth());
            Var.pushThreadBindings(Map.of(RT.OUT, pw));
            try {
                writeOut(obj);
                pw.newline(NewlineKind.LITERAL);
            } finally {
                pw.flushBufferOnly();
                Var.popThreadBindings();
            }
            if (RT.truthy(RT.FLUSH_ON_NEWLINE.deref())) {
                try { target.flush(); } catch (IOException e) { throw RT.sneakyThrow(e); }
            }
        }
    }

    private static void writeOut(Object obj) {
        Writer w = currentWriter();
        if (RT.truthy(RT.PRINT_META.deref()) && obj instanceof IMeta im && im.meta() != null && im.meta().count() > 0) {
            IPersistentMap m = PersistentHashMap.orderedView(im.meta());
            if (w instanceof PrettyWriter pw) {
                pw.startBlock(null, null, null);
                try {
                    writeStr(pw, "^");
                    writeOutNoMeta(m);
                    writeStr(pw, " ");
                    pw.newline(NewlineKind.LINEAR);
                    writeOutNoMeta(obj);
                } finally {
                    pw.endBlock();
                }
            } else {
                writeStr(w, "^");
                writeOutNoMeta(m);
                writeStr(w, " ");
                writeOutNoMeta(obj);
            }
            return;
        }
        writeOutNoMeta(obj);
    }

    private static void writeOutNoMeta(Object obj) {
        Object disp = PRINT_PPRINT_DISPATCH.deref();
        if (disp instanceof Fn fn) {
            fn.invoke(obj);
        } else {
            simpleDispatch(obj);
        }
    }

    private static Object simpleDispatch(Object obj) {
        Writer w = currentWriter();
        if (obj == null) {
            writeStr(w, "nil");
            return null;
        }
        if (obj instanceof Var v) {
            writeStr(w, "#'" + v.ns.name.name + "/" + v.sym.name);
            return null;
        }
        if (obj instanceof Calendar cal) {
            writeStr(w, RT.printString(cal, true));
            return null;
        }
        if (obj instanceof Atom.FutureObj || obj instanceof Atom.Promise || obj instanceof Agent
                || obj instanceof Atom || obj instanceof Ref || obj instanceof Atom.Delay) {
            pprintIDeref(obj, w);
            return null;
        }
        if (obj instanceof PersistentQueue q) {
            pprintSeqLike(q.seq(), "<-(", ")-<", " ", w);
            return null;
        }
        if (obj instanceof IPersistentVector v) {
            pprintSeqLike(v.seq(), "[", "]", " ", w);
            return null;
        }
        if (obj instanceof IPersistentSet s) {
            pprintSeqLike(s.seq(), "#{", "}", " ", w);
            return null;
        }
        if (obj instanceof IPersistentMap m) {
            pprintMap(m, w);
            return null;
        }
        if (obj instanceof ISeq s) {
            pprintSeqLike(s, "(", ")", " ", w);
            return null;
        }
        if (obj.getClass().isArray()) {
            pprintArray(obj, w);
            return null;
        }
        writeStr(w, formatAtom(obj, RT.truthy(RT.PRINT_READABLY.deref())));
        return null;
    }

    private static void pprintIDeref(Object obj, Writer w) {
        String typeName;
        Object val;
        if (obj instanceof Atom.FutureObj f) {
            typeName = "Future";
            val = f.isDone() ? f.deref() : Keyword.intern("pending");
        } else if (obj instanceof Atom.Promise p) {
            typeName = "Promise";
            val = p.isRealized() ? p.deref() : Keyword.intern("pending");
        } else if (obj instanceof Agent a) {
            typeName = "Agent";
            val = a.deref();
        } else if (obj instanceof Atom a) {
            typeName = "Atom";
            val = a.deref();
        } else if (obj instanceof Ref r) {
            typeName = "Ref";
            val = r.deref();
        } else {
            Atom.Delay d = (Atom.Delay) obj;
            typeName = "Delay";
            val = d.isRealized() ? d.deref() : Keyword.intern("pending");
        }
        String hex = Integer.toHexString(System.identityHashCode(obj));
        String header = "#<" + typeName + "@" + hex + ": ";
        if (w instanceof PrettyWriter pw) {
            pw.startBlock(null, null, ">");
            try {
                writeStr(pw, header);
                pw.indent(false, 2);
                pw.newline(NewlineKind.LINEAR);
                writeOut(val);
            } finally {
                pw.endBlock();
            }
        } else {
            writeStr(w, header);
            writeOut(val);
            writeStr(w, ">");
        }
    }

    private static boolean checkPrintLevelExceeded(Writer w) {
        Object lvlObj = RT.PRINT_LEVEL.deref();
        if (lvlObj instanceof Number n && CURRENT_PRINT_LEVEL.get() >= n.intValue()) {
            writeStr(w, "#");
            return true;
        }
        return false;
    }

    private static int getPrintLengthLimit() {
        Object lenObj = RT.PRINT_LENGTH.deref();
        return lenObj instanceof Number n ? n.intValue() : -1;
    }

    private static void pprintSeqLike(ISeq seq, String prefix, String suffix, String sep, Writer w) {
        if (checkPrintLevelExceeded(w)) return;
        int prevLvl = CURRENT_PRINT_LEVEL.get();
        CURRENT_PRINT_LEVEL.set(prevLvl + 1);
        int limit = getPrintLengthLimit();
        try {
            if (w instanceof PrettyWriter pw) {
                pw.startBlock(prefix, null, suffix);
                try {
                    int i = 0;
                    for (ISeq s = seq; s != null; s = s.next(), i++) {
                        if (i > 0) {
                            writeStr(pw, sep);
                            pw.newline(NewlineKind.LINEAR);
                        }
                        if (limit >= 0 && i >= limit) {
                            writeStr(pw, "...");
                            break;
                        }
                        writeOut(s.first());
                    }
                } finally {
                    pw.endBlock();
                }
            } else {
                writeStr(w, prefix);
                int i = 0;
                for (ISeq s = seq; s != null; s = s.next(), i++) {
                    if (i > 0) writeStr(w, sep);
                    if (limit >= 0 && i >= limit) {
                        writeStr(w, "...");
                        break;
                    }
                    writeOut(s.first());
                }
                writeStr(w, suffix);
            }
        } finally {
            CURRENT_PRINT_LEVEL.set(prevLvl);
        }
    }

    private static void pprintMap(IPersistentMap m, Writer w) {
        if (checkPrintLevelExceeded(w)) return;
        int prevLvl = CURRENT_PRINT_LEVEL.get();
        CURRENT_PRINT_LEVEL.set(prevLvl + 1);
        int limit = getPrintLengthLimit();
        try {
            String sharedNs = null;
            if (RT.truthy(RT.PRINT_READABLY.deref()) && !(m instanceof clojure.lang.IRecord)
                    && m.count() > 0 && RT.truthy(RT.PRINT_NAMESPACE_MAPS.deref())) {
                boolean allSame = true;
                for (ISeq s = m.seq(); s != null; s = s.next()) {
                    Object k = ((Map.Entry<?, ?>) s.first()).getKey();
                    String kns = null;
                    if (k instanceof Keyword kw) kns = kw.getNamespace();
                    else if (k instanceof Symbol sym) kns = sym.ns;
                    if (kns == null) { allSame = false; break; }
                    if (sharedNs == null) sharedNs = kns;
                    else if (!sharedNs.equals(kns)) { allSame = false; break; }
                }
                if (!allSame) sharedNs = null;
            }
            String openPrefix = (sharedNs != null) ? ("#:" + sharedNs + "{") : "{";
            if (w instanceof PrettyWriter pw) {
                pw.startBlock(openPrefix, null, "}");
                try {
                    int i = 0;
                    for (ISeq s = m.seq(); s != null; s = s.next(), i++) {
                        if (i > 0) {
                            writeStr(pw, ", ");
                            pw.newline(NewlineKind.LINEAR);
                        }
                        if (limit >= 0 && i >= limit) {
                            writeStr(pw, "...");
                            break;
                        }
                        Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
                        Object key = e.getKey();
                        if (sharedNs != null) {
                            if (key instanceof Keyword kw) key = Keyword.intern(kw.getName());
                            else if (key instanceof Symbol sym) key = Symbol.intern(sym.name);
                        }
                        pw.startBlock(null, null, null);
                        try {
                            writeOut(key);
                            writeStr(pw, " ");
                            pw.newline(NewlineKind.LINEAR);
                            writeOut(e.getValue());
                        } finally {
                            pw.endBlock();
                        }
                    }
                } finally {
                    pw.endBlock();
                }
            } else {
                writeStr(w, openPrefix);
                int i = 0;
                for (ISeq s = m.seq(); s != null; s = s.next(), i++) {
                    if (i > 0) writeStr(w, ", ");
                    if (limit >= 0 && i >= limit) { writeStr(w, "..."); break; }
                    Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
                    Object key = e.getKey();
                    if (sharedNs != null) {
                        if (key instanceof Keyword kw) key = Keyword.intern(kw.getName());
                        else if (key instanceof Symbol sym) key = Symbol.intern(sym.name);
                    }
                    writeOut(key);
                    writeStr(w, " ");
                    writeOut(e.getValue());
                }
                writeStr(w, "}");
            }
        } finally {
            CURRENT_PRINT_LEVEL.set(prevLvl);
        }
    }

    private static void pprintArray(Object arr, Writer w) {
        int len = java.lang.reflect.Array.getLength(arr);
        List<Object> items = new ArrayList<>(len);
        for (int i = 0; i < len; i++) items.add(java.lang.reflect.Array.get(arr, i));
        pprintSeqLike(items.isEmpty() ? null : PersistentList.create(items), "[", "]", ", ", w);
    }

    // ========================================================================
    // code-dispatch
    // ========================================================================

    private static final Map<String, String> READER_MACROS = Map.of(
            "quote", "'",
            "clojure.core/deref", "@",
            "deref", "@",
            "var", "#'",
            "clojure.core/unquote", "~",
            "unquote", "~",
            "clojure.core/unquote-splicing", "~@",
            "unquote-splicing", "~@"
    );

    private static Object codeDispatch(Object obj) {
        if (obj instanceof String str) {
            Writer w = currentWriter();
            if (!RT.truthy(RT.PRINT_READABLY.deref())) {
                writeStr(w, str);
            } else {
                StringBuilder sb = new StringBuilder(str.length() + 4);
                sb.append('"');
                for (int i = 0; i < str.length(); i++) {
                    char c = str.charAt(i);
                    switch (c) {
                        case '"' -> sb.append("\\\"");
                        case '\\' -> sb.append("\\\\");
                        case '\t' -> sb.append("\\t");
                        case '\r' -> sb.append("\\r");
                        case '\f' -> sb.append("\\f");
                        case '\b' -> sb.append("\\b");
                        default -> sb.append(c);
                    }
                }
                sb.append('"');
                writeStr(w, sb.toString());
            }
            return null;
        }
        if (!(obj instanceof ISeq seq) || seq.seq() == null) {
            return simpleDispatch(obj);
        }
        Writer w = currentWriter();
        if (checkPrintLevelExceeded(w)) return null;
        int prevLvl = CURRENT_PRINT_LEVEL.get();
        CURRENT_PRINT_LEVEL.set(prevLvl + 1);
        try {
            Object first = seq.first();
            ISeq rest = seq.next();
            if (first instanceof Symbol sym) {
                String full = sym.ns != null ? (sym.ns + "/" + sym.name) : sym.name;
                // Reader macros: 'x, @x, #'x, ~x, ~@x
                String rm = READER_MACROS.get(full);
                if (rm != null && rest != null && rest.next() == null) {
                    writeStr(w, rm);
                    writeOut(rest.first());
                    return null;
                }
                // Anonymous fn literal: (fn* [p1__123#] body)
                if ("fn*".equals(full) && rest != null && rest.first() instanceof PersistentVector params
                        && rest.next() != null && rest.next().next() == null) {
                    Map<Symbol, Symbol> anonMap = buildAnonParamMap(params);
                    if (anonMap != null) {
                        Object body = replaceAnonParams(rest.next().first(), anonMap);
                        writeStr(w, "#");
                        writeOut(body);
                        return null;
                    }
                }
                // Dispatch special forms by unqualified symbol name
                String sname = sym.name;
                switch (sname) {
                    case "defn", "defn-", "defmacro" -> {
                        pprintDefn(seq, w);
                        return null;
                    }
                    case "let", "binding", "loop", "with-open", "with-local-vars",
                         "when-let", "if-let", "doseq", "for", "dotimes" -> {
                        pprintLet(seq, w);
                        return null;
                    }
                    case "cond" -> {
                        pprintCond(seq, w);
                        return null;
                    }
                    case "ns" -> {
                        pprintNs(seq, w);
                        return null;
                    }
                    case "if", "if-not", "when", "when-not", "when-first", "while",
                         "def", "fn", "try", "catch", "defmethod", "defmulti",
                         "with-pprint-dispatch", "locking", "dosync" -> {
                        pprintHeadedForm(seq, 1, w);
                        return null;
                    }
                }
            }
            pprintSimpleCodeList(seq, w);
            return null;
        } finally {
            CURRENT_PRINT_LEVEL.set(prevLvl);
        }
    }

    private static Map<Symbol, Symbol> buildAnonParamMap(PersistentVector params) {
        if (params.count() == 0) return null;
        Map<Symbol, Symbol> map = new HashMap<>();
        int positional = 0;
        for (int i = 0; i < params.count(); i++) {
            Object p = params.nth(i);
            if (!(p instanceof Symbol sym) || sym.ns != null) return null;
            if ("&".equals(sym.name)) continue;
            if (sym.name.matches("p\\d+__\\d+#")) {
                positional++;
            } else if (sym.name.matches("rest__\\d+#")) {
                map.put(sym, Symbol.intern("%&"));
            } else {
                return null;
            }
        }
        if (positional == 0 && map.isEmpty()) return null;
        for (int i = 0; i < params.count(); i++) {
            Symbol sym = (Symbol) params.nth(i);
            if (sym.name.matches("p\\d+__\\d+#")) {
                int us = sym.name.indexOf("__");
                String num = sym.name.substring(1, us);
                map.put(sym, Symbol.intern(positional == 1 && "1".equals(num) ? "%" : "%" + num));
            }
        }
        return map;
    }

    private static Object replaceAnonParams(Object form, Map<Symbol, Symbol> map) {
        if (form instanceof Symbol s) return map.getOrDefault(s, s);
        if (form instanceof PersistentVector pv) {
            Object[] arr = new Object[pv.count()];
            for (int i = 0; i < arr.length; i++) arr[i] = replaceAnonParams(pv.nth(i), map);
            return PersistentVector.createOwning(arr);
        }
        if (form instanceof ISeq seq) {
            List<Object> out = new ArrayList<>();
            for (ISeq s = seq; s != null; s = s.next()) out.add(replaceAnonParams(s.first(), map));
            return PersistentList.create(out);
        }
        if (form instanceof IPersistentMap pm) {
            PersistentHashMap out = PersistentHashMap.EMPTY;
            for (ISeq s = pm.seq(); s != null; s = s.next()) {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
                out = out.assoc(replaceAnonParams(e.getKey(), map), replaceAnonParams(e.getValue(), map));
            }
            return out;
        }
        return form;
    }

    private static void pprintSimpleCodeList(ISeq seq, Writer w) {
        if (!(w instanceof PrettyWriter pw)) {
            pprintSeqLike(seq, "(", ")", " ", w);
            return;
        }
        int limit = getPrintLengthLimit();
        pw.startBlock("(", null, ")");
        try {
            writeOut(seq.first());
            pw.indent(false, 1); // 1 after '(' = 2 spaces total
            int i = 1;
            for (ISeq s = seq.next(); s != null; s = s.next(), i++) {
                writeStr(pw, " ");
                pw.newline(NewlineKind.LINEAR);
                if (limit >= 0 && i >= limit) {
                    writeStr(pw, "...");
                    break;
                }
                writeOut(s.first());
            }
        } finally {
            pw.endBlock();
        }
    }

    private static void pprintHeadedForm(ISeq seq, int headerArgs, Writer w) {
        if (!(w instanceof PrettyWriter pw)) {
            pprintSeqLike(seq, "(", ")", " ", w);
            return;
        }
        pw.startBlock("(", null, ")");
        try {
            writeOut(seq.first());
            ISeq s = seq.next();
            for (int h = 0; h < headerArgs && s != null; h++, s = s.next()) {
                writeStr(pw, " ");
                writeOut(s.first());
            }
            pw.indent(false, 1);
            for (; s != null; s = s.next()) {
                writeStr(pw, " ");
                pw.newline(NewlineKind.LINEAR);
                writeOut(s.first());
            }
        } finally {
            pw.endBlock();
        }
    }

    private static void pprintDefn(ISeq seq, Writer w) {
        if (!(w instanceof PrettyWriter pw) || seq.next() == null) {
            pprintSimpleCodeList(seq, w);
            return;
        }
        pw.startBlock("(", null, ")");
        try {
            ISeq s = seq;
            writeOut(s.first()); // defn
            s = s.next();
            pw.indent(false, 1);
            writeStr(pw, " ");
            pw.newline(NewlineKind.MISER);
            writeOut(s.first()); // name
            s = s.next();
            boolean hasDocOrAttr = false;
            if (s != null && s.first() instanceof String) {
                hasDocOrAttr = true;
                writeStr(pw, " ");
                pw.newline(NewlineKind.MANDATORY);
                writeOut(s.first());
                s = s.next();
            }
            if (s != null && s.first() instanceof IPersistentMap) {
                hasDocOrAttr = true;
                writeStr(pw, " ");
                pw.newline(NewlineKind.MANDATORY);
                writeOut(s.first());
                s = s.next();
            }
            if (s != null && s.first() instanceof PersistentVector) {
                writeStr(pw, " ");
                pw.newline(hasDocOrAttr ? NewlineKind.MANDATORY : NewlineKind.MISER);
                writeOut(s.first());
                s = s.next();
                for (; s != null; s = s.next()) {
                    writeStr(pw, " ");
                    pw.newline(NewlineKind.MANDATORY);
                    writeOut(s.first());
                }
            } else {
                for (; s != null; s = s.next()) {
                    writeStr(pw, " ");
                    pw.newline(NewlineKind.MANDATORY);
                    writeOut(s.first());
                }
            }
        } finally {
            pw.endBlock();
        }
    }

    private static void pprintLet(ISeq seq, Writer w) {
        if (!(w instanceof PrettyWriter pw) || seq.next() == null || !(seq.next().first() instanceof PersistentVector bindings)) {
            pprintSimpleCodeList(seq, w);
            return;
        }
        pw.startBlock("(", null, ")");
        try {
            writeOut(seq.first()); // let
            writeStr(pw, " ");
            // Bindings vector: pair by pair!
            pw.startBlock("[", null, "]");
            try {
                int cnt = bindings.count();
                for (int i = 0; i < cnt; i += 2) {
                    if (i > 0) {
                        writeStr(pw, " ");
                        pw.newline(NewlineKind.LINEAR);
                    }
                    writeOut(bindings.nth(i));
                    if (i + 1 < cnt) {
                        writeStr(pw, " ");
                        pw.newline(NewlineKind.MISER);
                        writeOut(bindings.nth(i + 1));
                    }
                }
            } finally {
                pw.endBlock();
            }
            pw.indent(false, 1);
            ISeq body = seq.next().next();
            for (ISeq s = body; s != null; s = s.next()) {
                writeStr(pw, " ");
                pw.newline(NewlineKind.LINEAR);
                writeOut(s.first());
            }
        } finally {
            pw.endBlock();
        }
    }

    private static void pprintCond(ISeq seq, Writer w) {
        if (!(w instanceof PrettyWriter pw) || seq.next() == null) {
            pprintSimpleCodeList(seq, w);
            return;
        }
        pw.startBlock("(", null, ")");
        try {
            writeOut(seq.first()); // cond
            pw.indent(false, 1);
            ISeq s = seq.next();
            while (s != null) {
                writeStr(pw, " ");
                pw.newline(NewlineKind.LINEAR);
                writeOut(s.first());
                s = s.next();
                if (s != null) {
                    writeStr(pw, " ");
                    pw.newline(NewlineKind.MISER);
                    writeOut(s.first());
                    s = s.next();
                }
            }
        } finally {
            pw.endBlock();
        }
    }

    private static void pprintNs(ISeq seq, Writer w) {
        if (!(w instanceof PrettyWriter pw) || seq.next() == null) {
            pprintSimpleCodeList(seq, w);
            return;
        }
        pw.startBlock("(", null, ")");
        try {
            writeOut(seq.first()); // ns
            ISeq s = seq.next();
            writeStr(pw, " ");
            writeOut(s.first()); // ns-name
            s = s.next();
            pw.indent(false, 1);
            if (s != null && s.first() instanceof String) {
                writeStr(pw, " ");
                pw.newline(NewlineKind.MANDATORY);
                writeOut(s.first());
                s = s.next();
            }
            if (s != null && s.first() instanceof IPersistentMap) {
                writeStr(pw, " ");
                pw.newline(NewlineKind.MANDATORY);
                writeOut(s.first());
                s = s.next();
            }
            for (; s != null; s = s.next()) {
                writeStr(pw, " ");
                pw.newline(NewlineKind.MANDATORY);
                Object clause = s.first();
                if (clause instanceof ISeq cseq && cseq.seq() != null && cseq.first() instanceof Keyword ckw) {
                    pprintNsClause(cseq, ckw, pw);
                } else {
                    writeOut(clause);
                }
            }
        } finally {
            pw.endBlock();
        }
    }

    private static void pprintNsClause(ISeq cseq, Keyword ckw, PrettyWriter pw) {
        String kn = ckw.getName();
        pw.startBlock("(", null, ")");
        try {
            writeOut(ckw);
            ISeq s = cseq.next();
            if (s != null) {
                writeStr(pw, " ");
                pw.indent(true, 0); // align subsequent items under first arg after :use/:require/:import!
                boolean isFillSyms = !(s.first() instanceof IPersistentVector || s.first() instanceof ISeq);
                if ("refer-clojure".equals(kn)) {
                    for (ISeq p = s; p != null; p = p.next()) {
                        if (p != s) { writeStr(pw, " "); pw.newline(NewlineKind.FILL); }
                        writeOut(p.first());
                    }
                } else if (isFillSyms) {
                    // e.g. (:use clojure.set clojure.java.io ...)
                    for (ISeq p = s; p != null; p = p.next()) {
                        if (p != s) { writeStr(pw, " "); pw.newline(NewlineKind.FILL); }
                        writeOut(p.first());
                    }
                } else {
                    for (ISeq p = s; p != null; p = p.next()) {
                        if (p != s) { writeStr(pw, " "); pw.newline(NewlineKind.LINEAR); }
                        Object item = p.first();
                        if (item instanceof PersistentVector pv) {
                            pprintNsSpecVec(pv, "import".equals(kn), pw);
                        } else {
                            writeOut(item);
                        }
                    }
                }
            }
        } finally {
            pw.endBlock();
        }
    }

    private static void pprintNsSpecVec(PersistentVector pv, boolean isImport, PrettyWriter pw) {
        pw.startBlock("[", null, "]");
        try {
            int cnt = pv.count();
            if (cnt == 0) return;
            writeOut(pv.nth(0));
            if (isImport && cnt > 1) {
                writeStr(pw, " ");
                pw.indent(true, 0); // align wrapped classes under first class name!
                for (int i = 1; i < cnt; i++) {
                    if (i > 1) { writeStr(pw, " "); pw.newline(NewlineKind.FILL); }
                    writeOut(pv.nth(i));
                }
            } else {
                for (int i = 1; i < cnt; i++) {
                    writeStr(pw, " ");
                    Object elem = pv.nth(i);
                    if (i > 1 && pv.nth(i - 1) instanceof Keyword && (elem instanceof PersistentVector || elem instanceof ISeq)) {
                        pprintFillSeq(elem, pw);
                    } else {
                        writeOut(elem);
                    }
                }
            }
        } finally {
            pw.endBlock();
        }
    }

    private static void pprintFillSeq(Object coll, PrettyWriter pw) {
        String pfx = (coll instanceof PersistentVector) ? "[" : "(";
        String sfx = (coll instanceof PersistentVector) ? "]" : ")";
        pw.startBlock(pfx, null, sfx);
        try {
            boolean first = true;
            for (ISeq s = RT.seq(coll); s != null; s = s.next()) {
                if (!first) {
                    writeStr(pw, " ");
                    pw.newline(NewlineKind.FILL);
                }
                first = false;
                writeOut(s.first());
            }
        } finally {
            pw.endBlock();
        }
    }

    // ========================================================================
    // print-table
    // ========================================================================

    private static void printTableImpl(Object ksObj, Object rowsObj) {
        List<Object> rows = new ArrayList<>();
        for (ISeq s = RT.seq(rowsObj); s != null; s = s.next()) rows.add(s.first());
        if (rows.isEmpty()) return;
        List<Object> ks = new ArrayList<>();
        if (ksObj != null) {
            for (ISeq s = RT.seq(ksObj); s != null; s = s.next()) ks.add(s.first());
        } else {
            Object first = rows.get(0);
            if (first instanceof IPersistentMap pm) {
                for (ISeq s = pm.seq(); s != null; s = s.next()) ks.add(((Map.Entry<?, ?>) s.first()).getKey());
            }
        }
        int ncols = ks.size();
        int[] widths = new int[ncols];
        String[] headers = new String[ncols];
        for (int c = 0; c < ncols; c++) {
            Object k = ks.get(c);
            headers[c] = (k == null) ? "" : k.toString();
            widths[c] = headers[c].length();
        }
        List<String[]> cellRows = new ArrayList<>(rows.size());
        for (Object r : rows) {
            String[] cells = new String[ncols];
            for (int c = 0; c < ncols; c++) {
                Object v = RT.get(r, ks.get(c));
                cells[c] = (v == null) ? "" : v.toString();
                if (cells[c].length() > widths[c]) widths[c] = cells[c].length();
            }
            cellRows.add(cells);
        }
        StringBuilder sb = new StringBuilder();
        sb.append(LINE_SEP);
        sb.append('|');
        for (int c = 0; c < ncols; c++) {
            sb.append(' ').append(padLeft(headers[c], widths[c], ' ')).append(" |");
        }
        sb.append(LINE_SEP);
        sb.append('|');
        for (int c = 0; c < ncols; c++) {
            if (c > 0) sb.append('+');
            sb.append("-".repeat(widths[c] + 2));
        }
        sb.append('|').append(LINE_SEP);
        for (String[] cells : cellRows) {
            sb.append('|');
            for (int c = 0; c < ncols; c++) {
                sb.append(' ').append(padLeft(cells[c], widths[c], ' ')).append(" |");
            }
            sb.append(LINE_SEP);
        }
        writeStr(currentWriter(), sb.toString());
    }

    // ========================================================================
    // Atom Formatting with *print-base* and *print-radix*
    // ========================================================================

    private static String formatAtom(Object x, boolean readably) {
        int base = 10;
        Object pb = PRINT_BASE.deref();
        if (pb instanceof Number n) base = n.intValue();
        boolean radix = RT.truthy(PRINT_RADIX.deref());
        if (base != 10 || radix) {
            if (x instanceof Long || x instanceof Integer || x instanceof Short || x instanceof Byte || x instanceof BigInt || x instanceof BigInteger) {
                return formatIntInBase(toBigInt(x), base, radix);
            }
            if (x instanceof Ratio r) {
                return formatRatioInBase(r, base, radix);
            }
        }
        return RT.printString(x, readably);
    }

    private static BigInteger toBigInt(Object x) {
        if (x instanceof BigInteger bi) return bi;
        if (x instanceof BigInt bi) return bi.toBigInteger();
        if (x instanceof Number n) return BigInteger.valueOf(n.longValue());
        throw new IllegalArgumentException("Not an integer: " + x);
    }

    private static String formatIntInBase(BigInteger bi, int base, boolean radix) {
        boolean neg = bi.signum() < 0;
        String digits = bi.abs().toString(base);
        if (!radix) {
            return neg ? ("-" + digits) : digits;
        }
        String signed = neg ? ("-" + digits) : digits;
        if (base == 10) return signed + ".";
        if (base == 2) return "#b" + signed;
        if (base == 8) return "#o" + signed;
        if (base == 16) return "#x" + signed;
        return "#" + base + "r" + signed;
    }

    private static String formatRatioInBase(Ratio r, int base, boolean radix) {
        boolean neg = r.numerator.signum() < 0;
        String num = r.numerator.abs().toString(base);
        String den = r.denominator.toString(base);
        String body = (neg ? "-" : "") + num + "/" + den;
        if (!radix) return body;
        if (base == 2) return "#b" + body;
        if (base == 8) return "#o" + body;
        if (base == 16) return "#x" + body;
        return "#" + base + "r" + body;
    }

    // ========================================================================
    // Common Lisp cl-format Parser & Interpreter
    // ========================================================================

    private static Object clFormatFn(Object[] args) {
        if (args.length < 2) throw new IllegalArgumentException("cl-format requires at least 2 arguments");
        Object stream = args[0];
        Object fmtObj = args[1];
        Object[] fmtArgs = args.length > 2 ? Arrays.copyOfRange(args, 2, args.length) : Fn.EMPTY_ARGS;
        if (fmtObj instanceof Fn compiledFn) {
            Object[] callArgs = new Object[fmtArgs.length + 1];
            callArgs[0] = stream;
            System.arraycopy(fmtArgs, 0, callArgs, 1, fmtArgs.length);
            return compiledFn.applyTo(callArgs);
        }
        List<FmtOp> ops = parseFormat(String.valueOf(fmtObj));
        return executeFormat(stream, ops, fmtArgs);
    }

    private static Object executeFormat(Object stream, List<FmtOp> ops, Object[] fmtArgs) {
        boolean toString = (stream == null || Boolean.FALSE.equals(stream));
        StringWriter sw = toString ? new StringWriter() : null;
        Writer raw = toString ? sw : toWriter(stream);
        boolean ownsPretty = !(raw instanceof PrettyWriter);
        PrettyWriter pw = ownsPretty ? new PrettyWriter(raw, getRightMargin(), getMiserWidth()) : (PrettyWriter) raw;
        ArgNav nav = new ArgNav(fmtArgs, null);
        Var.pushThreadBindings(Map.of(RT.OUT, pw));
        try {
            if (ownsPretty) pw.startBlock(null, null, null);
            try {
                runOps(ops, nav, pw, null);
            } finally {
                if (ownsPretty) pw.endBlock();
            }
        } catch (UpAndOutException ignored) {
            // Top-level ~^ terminates cleanly
        } finally {
            if (ownsPretty) {
                pw.flushBufferOnly();
            }
            Var.popThreadBindings();
        }
        return toString ? sw.toString() : null;
    }

    // Format AST
    private sealed interface FmtParam permits IntParam, CharParam, VarParam, CountParam, DefaultParam {}
    private record IntParam(int val) implements FmtParam {}
    private record CharParam(char val) implements FmtParam {}
    private record VarParam() implements FmtParam {}
    private record CountParam() implements FmtParam {}
    private record DefaultParam() implements FmtParam {}

    private sealed interface FmtOp permits LiteralOp, DirectiveOp, CaseOp, CondOp, IterOp, JustOp {}
    private record LiteralOp(String text) implements FmtOp {}
    private record DirectiveOp(char cmd, List<FmtParam> params, boolean colon, boolean at, String slashName) implements FmtOp {}
    private record CaseOp(boolean colon, boolean at, List<FmtOp> body) implements FmtOp {}
    private record CondOp(List<FmtParam> params, boolean colon, boolean at, List<List<FmtOp>> clauses, int defaultClauseIdx) implements FmtOp {}
    private record IterOp(List<FmtParam> params, boolean colon, boolean at, boolean endColon, List<FmtOp> body) implements FmtOp {}
    private record JustOp(List<FmtParam> params, boolean colon, boolean at, boolean logicalBlock,
                          List<List<FmtOp>> segments, List<Boolean> segColon, List<Boolean> segAt,
                          List<List<FmtParam>> segParams) implements FmtOp {}

    private static final class ArgNav {
        final Object[] args;
        int pos = 0;
        final ArgNav parent;

        ArgNav(Object[] args, ArgNav parent) {
            this.args = args;
            this.parent = parent;
        }
        boolean hasNext() { return pos < args.length; }
        int remaining() { return Math.max(0, args.length - pos); }
        Object next() {
            if (pos >= args.length) throw new IllegalArgumentException("No more arguments for cl-format");
            return args[pos++];
        }
        Object peek() {
            if (pos >= args.length) throw new IllegalArgumentException("No more arguments for cl-format");
            return args[pos];
        }
        void moveRel(int delta) {
            pos = Math.max(0, Math.min(args.length, pos + delta));
        }
        void moveAbs(int idx) {
            pos = Math.max(0, Math.min(args.length, idx));
        }
    }

    private static final class UpAndOutException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        final boolean colon;
        UpAndOutException(boolean colon) { this.colon = colon; }
        @Override public Throwable fillInStackTrace() { return this; }
    }

    private static final class ParseState {
        final String fmt;
        int pos = 0;
        ParseState(String fmt) { this.fmt = fmt; }
    }

    private static List<FmtOp> parseFormat(String fmt) {
        ParseState ps = new ParseState(fmt);
        return parseUntil(ps, '\0', null);
    }

    private record EndToken(char cmd, boolean colon, boolean at, List<FmtParam> params) {}

    private static List<FmtOp> parseUntil(ParseState ps, char closeCmd, List<EndToken> stopHolder) {
        List<FmtOp> ops = new ArrayList<>();
        StringBuilder lit = new StringBuilder();
        String s = ps.fmt;
        int n = s.length();

        while (ps.pos < n) {
            char c = s.charAt(ps.pos);
            if (c != '~') {
                lit.append(c);
                ps.pos++;
                continue;
            }
            if (lit.length() > 0) {
                ops.add(new LiteralOp(lit.toString()));
                lit.setLength(0);
            }
            ps.pos++; // skip '~'
            List<FmtParam> params = parseParams(ps);
            boolean colon = false, at = false;
            while (ps.pos < n) {
                char m = s.charAt(ps.pos);
                if (m == ':') { colon = true; ps.pos++; }
                else if (m == '@') { at = true; ps.pos++; }
                else break;
            }
            if (ps.pos >= n) throw new IllegalArgumentException("Incomplete format directive at end of string");
            char cmd = s.charAt(ps.pos++);
            char ucmd = Character.toUpperCase(cmd);

            if (closeCmd != '\0' && (cmd == closeCmd || (cmd == ';' && (closeCmd == ']' || closeCmd == '>')))) {
                if (stopHolder != null) stopHolder.add(new EndToken(cmd, colon, at, params));
                return ops;
            }

            if (cmd == '\n' || cmd == '\r') {
                // ~<newline>: skip newline & following horizontal whitespace
                if (cmd == '\r' && ps.pos < n && s.charAt(ps.pos) == '\n') ps.pos++;
                if (at) ops.add(new LiteralOp(LINE_SEP));
                if (!colon) {
                    while (ps.pos < n) {
                        char ws = s.charAt(ps.pos);
                        if (ws == ' ' || ws == '\t') ps.pos++;
                        else break;
                    }
                }
                continue;
            }

            switch (cmd) {
                case '(' -> {
                    List<EndToken> end = new ArrayList<>();
                    List<FmtOp> body = parseUntil(ps, ')', end);
                    ops.add(new CaseOp(colon, at, body));
                }
                case '[' -> {
                    List<List<FmtOp>> clauses = new ArrayList<>();
                    int defIdx = -1;
                    while (true) {
                        List<EndToken> stop = new ArrayList<>();
                        List<FmtOp> cl = parseUntil(ps, ']', stop);
                        clauses.add(cl);
                        if (stop.isEmpty()) throw new IllegalArgumentException("Unclosed ~[ directive");
                        EndToken et = stop.get(0);
                        if (et.cmd == ']') break;
                        if (et.colon && defIdx == -1) defIdx = clauses.size();
                    }
                    ops.add(new CondOp(params, colon, at, clauses, defIdx));
                }
                case '{' -> {
                    List<EndToken> stop = new ArrayList<>();
                    List<FmtOp> body = parseUntil(ps, '}', stop);
                    boolean endColon = !stop.isEmpty() && stop.get(0).colon;
                    ops.add(new IterOp(params, colon, at, endColon, body));
                }
                case '<' -> {
                    List<List<FmtOp>> segs = new ArrayList<>();
                    List<Boolean> segColon = new ArrayList<>();
                    List<Boolean> segAt = new ArrayList<>();
                    List<List<FmtParam>> segParams = new ArrayList<>();
                    boolean logical = false;
                    while (true) {
                        List<EndToken> stop = new ArrayList<>();
                        List<FmtOp> seg = parseUntil(ps, '>', stop);
                        segs.add(seg);
                        if (stop.isEmpty()) throw new IllegalArgumentException("Unclosed ~< directive");
                        EndToken et = stop.get(0);
                        if (et.cmd == '>') {
                            logical = et.colon;
                            break;
                        }
                        segColon.add(et.colon);
                        segAt.add(et.at);
                        segParams.add(et.params);
                    }
                    ops.add(new JustOp(params, colon, at, logical, segs, segColon, segAt, segParams));
                }
                case '/' -> {
                    int endSlash = s.indexOf('/', ps.pos);
                    if (endSlash < 0) throw new IllegalArgumentException("Unclosed ~/.../ directive");
                    String fname = s.substring(ps.pos, endSlash);
                    ps.pos = endSlash + 1;
                    ops.add(new DirectiveOp('/', params, colon, at, fname));
                }
                default -> ops.add(new DirectiveOp(ucmd, params, colon, at, null));
            }
        }
        if (lit.length() > 0) ops.add(new LiteralOp(lit.toString()));
        return ops;
    }

    private static List<FmtParam> parseParams(ParseState ps) {
        List<FmtParam> params = new ArrayList<>();
        String s = ps.fmt;
        int n = s.length();
        boolean sawComma = false;
        while (ps.pos < n) {
            char c = s.charAt(ps.pos);
            if (c == '\'') {
                ps.pos++;
                if (ps.pos >= n) throw new IllegalArgumentException("Missing char after ' in format");
                params.add(new CharParam(s.charAt(ps.pos++)));
                sawComma = false;
            } else if (c == 'v' || c == 'V') {
                ps.pos++;
                params.add(new VarParam());
                sawComma = false;
            } else if (c == '#') {
                ps.pos++;
                params.add(new CountParam());
                sawComma = false;
            } else if (c == '+' || c == '-' || (c >= '0' && c <= '9')) {
                int start = ps.pos++;
                while (ps.pos < n && s.charAt(ps.pos) >= '0' && s.charAt(ps.pos) <= '9') ps.pos++;
                params.add(new IntParam(Integer.parseInt(s.substring(start, ps.pos))));
                sawComma = false;
            } else if (c == ',') {
                if (params.isEmpty() || sawComma) params.add(new DefaultParam());
                ps.pos++;
                sawComma = true;
                continue;
            } else {
                break;
            }
            if (ps.pos < n && s.charAt(ps.pos) == ',') {
                ps.pos++;
                sawComma = true;
            } else {
                break;
            }
        }
        if (sawComma) params.add(new DefaultParam());
        return params;
    }

    private static Object[] evalParams(List<FmtParam> params, ArgNav nav) {
        if (params.isEmpty()) return Fn.EMPTY_ARGS;
        Object[] out = new Object[params.size()];
        for (int i = 0; i < params.size(); i++) {
            FmtParam p = params.get(i);
            if (p instanceof IntParam ip) out[i] = ip.val;
            else if (p instanceof CharParam cp) out[i] = cp.val;
            else if (p instanceof VarParam) out[i] = nav.next();
            else if (p instanceof CountParam) out[i] = nav.remaining();
            else out[i] = null;
        }
        return out;
    }

    private static int intParam(Object[] ps, int idx, int def) {
        if (idx >= ps.length || ps[idx] == null) return def;
        if (ps[idx] instanceof Number n) return n.intValue();
        throw new IllegalArgumentException("Expected integer param, got: " + ps[idx]);
    }

    private static Integer optIntParam(Object[] ps, int idx) {
        if (idx >= ps.length || ps[idx] == null) return null;
        if (ps[idx] instanceof Number n) return n.intValue();
        throw new IllegalArgumentException("Expected integer param, got: " + ps[idx]);
    }

    private static char charParam(Object[] ps, int idx, char def) {
        if (idx >= ps.length || ps[idx] == null) return def;
        if (ps[idx] instanceof Character c) return c;
        if (ps[idx] instanceof String s && !s.isEmpty()) return s.charAt(0);
        throw new IllegalArgumentException("Expected char param, got: " + ps[idx]);
    }

    private static Character optCharParam(Object[] ps, int idx) {
        if (idx >= ps.length || ps[idx] == null) return null;
        if (ps[idx] instanceof Character c) return c;
        if (ps[idx] instanceof String s && !s.isEmpty()) return s.charAt(0);
        throw new IllegalArgumentException("Expected char param, got: " + ps[idx]);
    }

    private static void runOps(List<FmtOp> ops, ArgNav nav, Writer out, ArgNav outerIterNav) {
        for (FmtOp op : ops) {
            if (op instanceof LiteralOp lit) {
                writeStr(out, lit.text);
            } else if (op instanceof DirectiveOp d) {
                runDirective(d, nav, out, outerIterNav);
            } else if (op instanceof CaseOp co) {
                StringWriter buf = new StringWriter();
                PrettyWriter sub = new PrettyWriter(buf, getRightMargin(), getMiserWidth());
                Var.pushThreadBindings(Map.of(RT.OUT, sub));
                try {
                    runOps(co.body, nav, sub, outerIterNav);
                } finally {
                    sub.flushBufferOnly();
                    Var.popThreadBindings();
                    writeStr(out, convertCase(buf.toString(), co.colon, co.at));
                }
            } else if (op instanceof CondOp cond) {
                Object[] ps = evalParams(cond.params, nav);
                if (cond.colon && !cond.at) {
                    Object test = nav.next();
                    int idx = RT.truthy(test) ? 1 : 0;
                    if (idx < cond.clauses.size()) runOps(cond.clauses.get(idx), nav, out, outerIterNav);
                } else if (cond.at && !cond.colon) {
                    Object test = nav.peek();
                    if (RT.truthy(test)) {
                        runOps(cond.clauses.get(0), nav, out, outerIterNav);
                    } else {
                        nav.next();
                    }
                } else {
                    int idx = (ps.length > 0 && ps[0] != null) ? ((Number) ps[0]).intValue() : (int) Numbers.toLong(nav.next());
                    if (idx >= 0 && idx < cond.clauses.size()) {
                        runOps(cond.clauses.get(idx), nav, out, outerIterNav);
                    } else if (cond.defaultClauseIdx >= 0 && cond.defaultClauseIdx < cond.clauses.size()) {
                        runOps(cond.clauses.get(cond.defaultClauseIdx), nav, out, outerIterNav);
                    }
                }
            } else if (op instanceof IterOp it) {
                runIter(it, nav, out);
            } else if (op instanceof JustOp jo) {
                runJustOrBlock(jo, nav, out, outerIterNav);
            }
        }
    }

    private static void runIter(IterOp it, ArgNav nav, Writer out) {
        Object[] ps = evalParams(it.params, nav);
        Integer maxIters = optIntParam(ps, 0);
        List<FmtOp> body = it.body;
        if (body.isEmpty()) {
            Object dynFmt = nav.next();
            body = parseFormat(String.valueOf(dynFmt));
        }
        if (maxIters != null && maxIters == 0) {
            if (!it.at) nav.next();
            return;
        }
        int limit = (maxIters != null) ? maxIters : Integer.MAX_VALUE;

        if (!it.colon && !it.at) {
            // ~{...~}: iterate over single seq arg
            Object[] subArgs = toObjectArray(nav.next());
            ArgNav subNav = new ArgNav(subArgs, nav);
            int count = 0;
            try {
                while ((subNav.hasNext() || (it.endColon && count == 0)) && count < limit) {
                    int before = subNav.pos;
                    runOps(body, subNav, out, null);
                    count++;
                    if (subNav.pos == before && !subNav.hasNext()) break;
                }
            } catch (UpAndOutException ignored) {}
        } else if (it.colon && !it.at) {
            // ~:{...~}: iterate over seq of sublists
            Object[] sublists = toObjectArray(nav.next());
            ArgNav outerSub = new ArgNav(sublists, nav);
            int count = 0;
            try {
                while ((outerSub.hasNext() || (it.endColon && count == 0)) && count < limit) {
                    Object[] itemArgs = outerSub.hasNext() ? toObjectArray(outerSub.next()) : Fn.EMPTY_ARGS;
                    ArgNav itemNav = new ArgNav(itemArgs, outerSub);
                    try {
                        runOps(body, itemNav, out, outerSub);
                    } catch (UpAndOutException uao) {
                        if (uao.colon) break;
                    }
                    count++;
                }
            } catch (UpAndOutException ignored) {}
        } else if (!it.colon && it.at) {
            // ~@{...~}: iterate over remaining args in current nav
            int count = 0;
            try {
                while ((nav.hasNext() || (it.endColon && count == 0)) && count < limit) {
                    int before = nav.pos;
                    runOps(body, nav, out, null);
                    count++;
                    if (nav.pos == before && !nav.hasNext()) break;
                }
            } catch (UpAndOutException ignored) {}
        } else {
            // ~:@{...~}: iterate over remaining args as sublists
            int count = 0;
            try {
                while ((nav.hasNext() || (it.endColon && count == 0)) && count < limit) {
                    Object[] itemArgs = nav.hasNext() ? toObjectArray(nav.next()) : Fn.EMPTY_ARGS;
                    ArgNav itemNav = new ArgNav(itemArgs, nav);
                    try {
                        runOps(body, itemNav, out, nav);
                    } catch (UpAndOutException uao) {
                        if (uao.colon) break;
                    }
                    count++;
                }
            } catch (UpAndOutException ignored) {}
        }
    }

    private static void runJustOrBlock(JustOp jo, ArgNav nav, Writer out, ArgNav outerIterNav) {
        if (jo.logicalBlock) {
            // Logical block ~<...~:>
            String prefix = null;
            String perLinePrefix = null;
            String suffix = null;
            List<FmtOp> bodyOps;
            if (jo.segments.size() == 1) {
                if (jo.colon) { prefix = "("; suffix = ")"; }
                bodyOps = jo.segments.get(0);
            } else if (jo.segments.size() == 2) {
                String pfxStr = evalSegmentText(jo.segments.get(0), nav);
                if (jo.segAt.get(0)) perLinePrefix = pfxStr;
                else prefix = pfxStr;
                bodyOps = jo.segments.get(1);
            } else {
                String pfxStr = evalSegmentText(jo.segments.get(0), nav);
                if (jo.segAt.get(0)) perLinePrefix = pfxStr;
                else prefix = pfxStr;
                bodyOps = jo.segments.get(1);
                suffix = evalSegmentText(jo.segments.get(2), nav);
            }
            ArgNav blockNav = jo.at ? nav : new ArgNav(toObjectArray(nav.next()), nav);
            if (out instanceof PrettyWriter pw) {
                pw.startBlock(prefix, perLinePrefix, suffix);
                try {
                    runOps(bodyOps, blockNav, pw, outerIterNav);
                } catch (UpAndOutException ignored) {
                } finally {
                    pw.endBlock();
                }
            } else {
                if (prefix != null) writeStr(out, prefix);
                try {
                    runOps(bodyOps, blockNav, out, outerIterNav);
                } catch (UpAndOutException ignored) {}
                if (suffix != null) writeStr(out, suffix);
            }
            return;
        }

        // Justification mode ~<...~>
        Object[] ps = evalParams(jo.params, nav);
        int mincol = intParam(ps, 0, 0);
        int colinc = intParam(ps, 1, 1);
        int minpad = intParam(ps, 2, 0);
        char padchar = charParam(ps, 3, ' ');

        boolean hasOverflow = !jo.segColon.isEmpty() && jo.segColon.get(0);
        int startSeg = hasOverflow ? 1 : 0;
        String overflowText = null;
        int spare = 0;
        int lineWidth = getRightMargin();
        if (hasOverflow) {
            Object[] ovParams = evalParams(jo.segParams.get(0), nav);
            spare = intParam(ovParams, 0, 0);
            lineWidth = intParam(ovParams, 1, getRightMargin());
            overflowText = evalSegmentText(jo.segments.get(0), nav);
        }

        List<String> rendered = new ArrayList<>();
        for (int i = startSeg; i < jo.segments.size(); i++) {
            StringWriter sw = new StringWriter();
            try {
                runOps(jo.segments.get(i), nav, sw, outerIterNav);
                rendered.add(sw.toString());
            } catch (UpAndOutException uao) {
                // Segment terminated via ~^: discard partial segment (or keep only if non-empty? CL spec discards current segment!)
                break;
            }
        }
        if (rendered.isEmpty()) return;

        int textLen = 0;
        for (String r : rendered) textLen += r.length();

        boolean padLeft = jo.colon || (rendered.size() == 1 && !jo.at);
        boolean padRight = jo.at;
        int numGaps = (rendered.size() - 1) + (padLeft ? 1 : 0) + (padRight ? 1 : 0);
        int minTotal = textLen + numGaps * minpad;
        int targetLen;
        if (minTotal <= mincol) {
            targetLen = mincol;
        } else if (colinc > 0) {
            int over = minTotal - mincol;
            int steps = (over + colinc - 1) / colinc;
            targetLen = mincol + steps * colinc;
        } else {
            targetLen = minTotal;
        }
        int totalPad = Math.max(numGaps * minpad, targetLen - textLen);

        StringBuilder result = new StringBuilder();
        if (numGaps == 0) {
            result.append(rendered.get(0));
        } else {
            int basePad = totalPad / numGaps;
            int extra = totalPad % numGaps;
            int gapIdx = 0;
            if (padLeft) {
                int p = basePad + (gapIdx++ < extra ? 1 : 0);
                result.append(String.valueOf(padchar).repeat(p));
            }
            for (int i = 0; i < rendered.size(); i++) {
                if (i > 0) {
                    int p = basePad + (gapIdx++ < extra ? 1 : 0);
                    result.append(String.valueOf(padchar).repeat(p));
                }
                result.append(rendered.get(i));
            }
            if (padRight) {
                int p = basePad + (gapIdx < extra ? 1 : 0);
                result.append(String.valueOf(padchar).repeat(p));
            }
        }

        if (hasOverflow && overflowText != null) {
            int curCol = 0;
            if (out instanceof PrettyWriter pw) curCol = pw.getColumn();
            else if (out instanceof ColumnWriter cw) curCol = cw.getColumn();
            if (curCol + result.length() + spare > lineWidth) {
                writeStr(out, overflowText);
            }
        }
        writeStr(out, result.toString());
    }

    private static String evalSegmentText(List<FmtOp> seg, ArgNav nav) {
        StringWriter sw = new StringWriter();
        runOps(seg, nav, sw, null);
        return sw.toString();
    }

    private static void runDirective(DirectiveOp d, ArgNav nav, Writer out, ArgNav outerIterNav) {
        Object[] ps = evalParams(d.params, nav);
        switch (d.cmd) {
            case 'A', 'S' -> {
                Object val = nav.next();
                boolean readably = (d.cmd == 'S');
                String s = (val == null) ? "nil" : formatAtom(val, readably);
                int mincol = intParam(ps, 0, 0);
                int colinc = intParam(ps, 1, 1);
                int minpad = intParam(ps, 2, 0);
                char padchar = charParam(ps, 3, ' ');
                writeStr(out, padField(s, mincol, colinc, minpad, padchar, d.at));
            }
            case 'W' -> {
                Object val = nav.next();
                Var.pushThreadBindings(Map.of(RT.OUT, out));
                try {
                    writeOut(val);
                } finally {
                    Var.popThreadBindings();
                }
            }
            case 'D', 'B', 'O', 'X' -> {
                int radix = switch (d.cmd) { case 'B' -> 2; case 'O' -> 8; case 'X' -> 16; default -> 10; };
                formatRadix(nav.next(), radix, ps, 0, d.colon, d.at, out);
            }
            case 'R' -> {
                if (ps.length > 0 && ps[0] != null) {
                    int radix = intParam(ps, 0, 10);
                    formatRadix(nav.next(), radix, ps, 1, d.colon, d.at, out);
                } else {
                    Object arg = nav.next();
                    writeStr(out, formatEnglishOrRoman(arg, d.colon, d.at));
                }
            }
            case 'F' -> writeStr(out, formatFixed(nav.next(), ps, d.at));
            case 'E' -> writeStr(out, formatExponential(nav.next(), ps, d.at));
            case 'G' -> writeStr(out, formatGeneral(nav.next(), ps, d.at));
            case '$' -> writeStr(out, formatMonetary(nav.next(), ps, d.colon, d.at));
            case 'C' -> writeStr(out, formatChar(nav.next(), d.colon, d.at));
            case 'P' -> {
                if (d.colon) nav.moveRel(-1);
                Object arg = nav.next();
                boolean singular = (arg instanceof Number n && Numbers.equiv(n, 1L));
                if (d.at) writeStr(out, singular ? "y" : "ies");
                else writeStr(out, singular ? "" : "s");
            }
            case '%' -> {
                int n = intParam(ps, 0, 1);
                for (int i = 0; i < n; i++) {
                    if (out instanceof PrettyWriter pw) pw.newline(NewlineKind.LITERAL);
                    else writeStr(out, LINE_SEP);
                }
            }
            case '&' -> {
                int n = intParam(ps, 0, 1);
                if (n > 0) {
                    freshLine(out);
                    for (int i = 1; i < n; i++) {
                        if (out instanceof PrettyWriter pw) pw.newline(NewlineKind.LITERAL);
                        else writeStr(out, LINE_SEP);
                    }
                }
            }
            case '|' -> {
                int n = intParam(ps, 0, 1);
                writeStr(out, "\f".repeat(Math.max(0, n)));
            }
            case '~' -> {
                int n = intParam(ps, 0, 1);
                writeStr(out, "~".repeat(Math.max(0, n)));
            }
            case 'T' -> {
                int colnum = intParam(ps, 0, 1);
                int colinc = intParam(ps, 1, 1);
                TabKind tk = d.colon
                        ? (d.at ? TabKind.SECTION_RELATIVE : TabKind.SECTION)
                        : (d.at ? TabKind.LINE_RELATIVE : TabKind.LINE);
                if (out instanceof PrettyWriter pw) pw.tab(tk, colnum, colinc);
                else writeTabDirect(out, tk, colnum, colinc);
            }
            case '_' -> {
                NewlineKind nk;
                if (d.colon && d.at) nk = NewlineKind.MANDATORY;
                else if (d.colon) nk = NewlineKind.FILL;
                else if (d.at) nk = NewlineKind.MISER;
                else nk = NewlineKind.LINEAR;
                if (out instanceof PrettyWriter pw) pw.newline(nk);
                else if (nk == NewlineKind.MANDATORY) writeStr(out, LINE_SEP);
            }
            case 'I' -> {
                int n = intParam(ps, 0, 0);
                if (out instanceof PrettyWriter pw) pw.indent(d.colon, n);
            }
            case '*' -> {
                if (d.at) {
                    nav.moveAbs(intParam(ps, 0, 0));
                } else if (d.colon) {
                    nav.moveRel(-intParam(ps, 0, 1));
                } else {
                    nav.moveRel(intParam(ps, 0, 1));
                }
            }
            case '?' -> {
                Object subFmt = nav.next();
                List<FmtOp> subOps = parseFormat(String.valueOf(subFmt));
                if (d.at) {
                    runOps(subOps, nav, out, outerIterNav);
                } else {
                    ArgNav subNav = new ArgNav(toObjectArray(nav.next()), nav);
                    try {
                        runOps(subOps, subNav, out, null);
                    } catch (UpAndOutException ignored) {}
                }
            }
            case '^' -> {
                boolean escape = false;
                if (ps.length == 0) {
                    if (d.colon) {
                        escape = (outerIterNav == null || !outerIterNav.hasNext());
                    } else {
                        escape = !nav.hasNext();
                    }
                } else if (ps.length == 1) {
                    escape = ps[0] != null && Numbers.toLong(ps[0]) == 0;
                } else if (ps.length == 2) {
                    escape = ps[0] != null && ps[1] != null && Numbers.toLong(ps[0]) == Numbers.toLong(ps[1]);
                } else {
                    long a = Numbers.toLong(ps[0]);
                    long b = Numbers.toLong(ps[1]);
                    long c = Numbers.toLong(ps[2]);
                    escape = (a <= b && b <= c);
                }
                if (escape) throw new UpAndOutException(d.colon);
            }
            case '/' -> {
                Object val = nav.next();
                String fnStr = d.slashName;
                int sl = fnStr.indexOf('/');
                Symbol sym = (sl >= 0) ? Symbol.intern(fnStr.substring(0, sl), fnStr.substring(sl + 1)) : Symbol.intern(fnStr);
                Var v = Compiler.lookupVar(RT.currentNS(), sym, false);
                if (v == null || !v.isBound()) throw new IllegalArgumentException("Unable to resolve ~/.../ fn: " + fnStr);
                Object[] fnArgs = new Object[4 + ps.length];
                fnArgs[0] = out;
                fnArgs[1] = val;
                fnArgs[2] = Boolean.valueOf(d.colon);
                fnArgs[3] = Boolean.valueOf(d.at);
                System.arraycopy(ps, 0, fnArgs, 4, ps.length);
                ((Fn) v.deref()).applyTo(fnArgs);
            }
            default -> throw new IllegalArgumentException("Unsupported cl-format directive: ~" + d.cmd);
        }
    }

    private static Object[] toObjectArray(Object coll) {
        if (coll == null) return Fn.EMPTY_ARGS;
        if (coll instanceof Object[] arr) return arr;
        if (coll instanceof String s) {
            Object[] chars = new Object[s.length()];
            for (int i = 0; i < s.length(); i++) chars[i] = s.charAt(i);
            return chars;
        }
        return RT.toArray(coll);
    }

    private static String padField(String s, int mincol, int colinc, int minpad, char padchar, boolean padLeft) {
        int pad = minpad;
        int len = s.length() + pad;
        if (len < mincol) {
            int rem = mincol - len;
            int steps = colinc > 0 ? (rem + colinc - 1) / colinc : 1;
            pad += steps * (colinc > 0 ? colinc : rem);
        }
        if (pad <= 0) return s;
        String p = String.valueOf(padchar).repeat(pad);
        return padLeft ? (p + s) : (s + p);
    }

    private static String padLeft(String s, int width, char padchar) {
        if (s.length() >= width) return s;
        return String.valueOf(padchar).repeat(width - s.length()) + s;
    }

    // ========================================================================
    // Integer / Radix / English Cardinal & Ordinal / Roman Formatting
    // ========================================================================

    private static BigInteger tryExtractExactInt(Object arg) {
        if (arg instanceof Long l) return BigInteger.valueOf(l);
        if (arg instanceof Integer i) return BigInteger.valueOf(i);
        if (arg instanceof Short s) return BigInteger.valueOf(s);
        if (arg instanceof Byte b) return BigInteger.valueOf(b);
        if (arg instanceof BigInt bi) return bi.toBigInteger();
        if (arg instanceof BigInteger bi) return bi;
        if (arg instanceof Double d) {
            if (!Double.isFinite(d)) return null;
            BigDecimal bd = BigDecimal.valueOf(d);
            try { return bd.toBigIntegerExact(); } catch (ArithmeticException e) { return null; }
        }
        if (arg instanceof Float f) {
            if (!Float.isFinite(f)) return null;
            BigDecimal bd = BigDecimal.valueOf(f.doubleValue());
            try { return bd.toBigIntegerExact(); } catch (ArithmeticException e) { return null; }
        }
        if (arg instanceof BigDecimal bd) {
            try { return bd.toBigIntegerExact(); } catch (ArithmeticException e) { return null; }
        }
        return null;
    }

    private static void formatRadix(Object arg, int radix, Object[] ps, int offset, boolean colon, boolean at, Writer out) {
        int mincol = intParam(ps, offset, 0);
        char padchar = charParam(ps, offset + 1, ' ');
        char commachar = charParam(ps, offset + 2, ',');
        int commaint = intParam(ps, offset + 3, 3);
        BigInteger bi = tryExtractExactInt(arg);
        if (bi == null) {
            String s = formatAtom(arg, false);
            writeStr(out, padLeft(s, mincol, padchar));
            return;
        }
        boolean neg = bi.signum() < 0;
        String digits = bi.abs().toString(radix);
        if (colon && commaint > 0 && digits.length() > commaint) {
            digits = insertCommas(digits, commachar, commaint);
        }
        String sign = neg ? "-" : (at ? "+" : "");
        writeStr(out, padLeft(sign + digits, mincol, padchar));
    }

    private static String insertCommas(String digits, char commachar, int interval) {
        StringBuilder sb = new StringBuilder(digits.length() + digits.length() / interval);
        int n = digits.length();
        for (int i = 0; i < n; i++) {
            if (i > 0 && (n - i) % interval == 0) sb.append(commachar);
            sb.append(digits.charAt(i));
        }
        return sb.toString();
    }

    private static final String[] CARD_ONES = {
            "", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen"
    };
    private static final String[] ORD_ONES = {
            "", "first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth",
            "tenth", "eleventh", "twelfth", "thirteenth", "fourteenth", "fifteenth", "sixteenth", "seventeenth", "eighteenth", "nineteenth"
    };
    private static final String[] CARD_TENS = {
            "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety"
    };
    private static final String[] ORD_TENS = {
            "", "", "twentieth", "thirtieth", "fortieth", "fiftieth", "sixtieth", "seventieth", "eightieth", "ninetieth"
    };
    private static final String[] SCALES = {
            "", "thousand", "million", "billion", "trillion", "quadrillion", "quintillion",
            "sextillion", "septillion", "octillion", "nonillion", "decillion", "undecillion",
            "duodecillion", "tredecillion", "quattuordecillion", "quindecillion", "sexdecillion",
            "septendecillion", "octodecillion", "novemdecillion", "vigintillion"
    };

    private static String formatEnglishOrRoman(Object arg, boolean colon, boolean at) {
        BigInteger bi = tryExtractExactInt(arg);
        if (bi == null) return formatAtom(arg, false);
        if (at) {
            if (bi.compareTo(BigInteger.ONE) >= 0 && bi.compareTo(BigInteger.valueOf(3999)) <= 0) {
                return toRoman(bi.intValue(), colon);
            }
            String digits = insertCommas(bi.abs().toString(), ',', 3);
            return bi.signum() < 0 ? ("-" + digits) : digits;
        }
        if (bi.signum() == 0) return colon ? "zeroth" : "zero";
        boolean neg = bi.signum() < 0;
        BigInteger abs = bi.abs();
        String digits = abs.toString();
        int groups = (digits.length() + 2) / 3;
        if (groups > SCALES.length) {
            String comma = insertCommas(digits, ',', 3);
            String base = neg ? ("-" + comma) : comma;
            if (!colon) return base;
            int lastTwo = abs.mod(BigInteger.valueOf(100)).intValue();
            int lastOne = lastTwo % 10;
            String suf = (lastTwo >= 11 && lastTwo <= 13) ? "th"
                    : (lastOne == 1 ? "st" : (lastOne == 2 ? "nd" : (lastOne == 3 ? "rd" : "th")));
            return base + suf;
        }
        List<String> parts = new ArrayList<>();
        int rem = digits.length() % 3;
        int pos = 0;
        int lastNonZeroGroupIdx = -1;
        int[] vals = new int[groups];
        for (int g = 0; g < groups; g++) {
            int len = (g == 0 && rem != 0) ? rem : 3;
            vals[g] = Integer.parseInt(digits.substring(pos, pos + len));
            pos += len;
            if (vals[g] != 0) lastNonZeroGroupIdx = g;
        }
        for (int g = 0; g < groups; g++) {
            int v = vals[g];
            if (v == 0) continue;
            int scaleIdx = groups - 1 - g;
            boolean isLast = (g == lastNonZeroGroupIdx);
            if (scaleIdx == 0) {
                parts.add(hundredsToWords(v, colon && isLast));
            } else {
                String w = hundredsToWords(v, false) + " " + SCALES[scaleIdx];
                if (colon && isLast) w += "th";
                parts.add(w);
            }
        }
        String joined = String.join(", ", parts);
        return neg ? ("minus " + joined) : joined;
    }

    private static String hundredsToWords(int n, boolean ordinal) {
        int h = n / 100;
        int r = n % 100;
        StringBuilder sb = new StringBuilder();
        if (h > 0) {
            sb.append(CARD_ONES[h]).append(r == 0 && ordinal ? " hundredth" : " hundred");
            if (r > 0) sb.append(' ');
        }
        if (r > 0) {
            if (r < 20) {
                sb.append(ordinal ? ORD_ONES[r] : CARD_ONES[r]);
            } else {
                int t = r / 10;
                int o = r % 10;
                if (o == 0) {
                    sb.append(ordinal ? ORD_TENS[t] : CARD_TENS[t]);
                } else {
                    sb.append(CARD_TENS[t]).append('-').append(ordinal ? ORD_ONES[o] : CARD_ONES[o]);
                }
            }
        }
        return sb.toString();
    }

    private static String toRoman(int n, boolean oldStyle) {
        int[] vals = oldStyle
                ? new int[]{1000, 500, 100, 50, 10, 5, 1}
                : new int[]{1000, 900, 500, 400, 100, 90, 50, 40, 10, 9, 5, 4, 1};
        String[] syms = oldStyle
                ? new String[]{"M", "D", "C", "L", "X", "V", "I"}
                : new String[]{"M", "CM", "D", "CD", "C", "XC", "L", "XL", "X", "IX", "V", "IV", "I"};
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < vals.length; i++) {
            while (n >= vals[i]) {
                sb.append(syms[i]);
                n -= vals[i];
            }
        }
        return sb.toString();
    }

    // ========================================================================
    // Floating-Point Directives: ~F, ~E, ~G, ~$
    // ========================================================================

    private static BigDecimal toBigDecimal(Object arg) {
        if (arg instanceof BigDecimal bd) return bd;
        if (arg instanceof Long l) return BigDecimal.valueOf(l);
        if (arg instanceof Integer i) return BigDecimal.valueOf(i);
        if (arg instanceof Short s) return BigDecimal.valueOf(s);
        if (arg instanceof Byte b) return BigDecimal.valueOf(b);
        if (arg instanceof BigInt bi) return new BigDecimal(bi.toBigInteger());
        if (arg instanceof BigInteger bi) return new BigDecimal(bi);
        if (arg instanceof Double d) {
            if (!Double.isFinite(d)) return null;
            return new BigDecimal(Double.toString(d));
        }
        if (arg instanceof Float f) {
            if (!Float.isFinite(f)) return null;
            return new BigDecimal(Float.toString(f));
        }
        if (arg instanceof Ratio r) {
            BigDecimal num = new BigDecimal(r.numerator);
            BigDecimal den = new BigDecimal(r.denominator);
            Object mcObj = RT.MATH_CONTEXT.deref();
            if (mcObj instanceof MathContext mc) {
                return num.divide(den, mc);
            }
            try {
                return num.divide(den);
            } catch (ArithmeticException e) {
                return num.divide(den, MathContext.DECIMAL128);
            }
        }
        return null;
    }

    /**
     * Normalized decimal representation: abs(val) = 0.<digits> * 10^exp (or digits="0", exp=0 for zero).
     */
    private static final class DecParts {
        final boolean neg;
        final String digits; // unscaled significant digits without leading zeros (or "0")
        final int exp;       // position of decimal point relative to start of digits: value = 0.digits * 10^exp
        final boolean isZero;

        DecParts(boolean neg, String digits, int exp, boolean isZero) {
            this.neg = neg;
            this.digits = digits;
            this.exp = exp;
            this.isZero = isZero;
        }
    }

    private static DecParts splitDecimal(BigDecimal bd, int scaleShift) {
        boolean neg = bd.signum() < 0;
        BigDecimal abs = bd.abs();
        if (abs.signum() == 0) {
            return new DecParts(neg, "0", 0, true);
        }
        BigDecimal scaled = (scaleShift != 0) ? abs.scaleByPowerOfTen(scaleShift) : abs;
        BigDecimal stripped = scaled.stripTrailingZeros();
        String unscaled = stripped.unscaledValue().toString();
        int exp = unscaled.length() - stripped.scale();
        return new DecParts(neg, unscaled, exp, false);
    }

    /**
     * Rounds the decimal string `digits` (representing 0.digits * 10^exp) to `sigCount` digits (HALF_UP).
     * Returns {roundedDigits, newExp}.
     */
    private static Object[] roundDigits(String digits, int exp, int sigCount) {
        if (sigCount < 0) {
            return new Object[]{"0", 0};
        }
        if (sigCount == 0) {
            // Rounding to 0 digits: if first digit >= 5, carries to "1" at exp+1!
            if (!digits.isEmpty() && digits.charAt(0) >= '5') {
                return new Object[]{"1", exp + 1};
            }
            return new Object[]{"0", 0};
        }
        if (digits.length() <= sigCount) {
            StringBuilder sb = new StringBuilder(digits);
            while (sb.length() < sigCount) sb.append('0');
            return new Object[]{sb.toString(), exp};
        }
        boolean roundUp = digits.charAt(sigCount) >= '5';
        char[] buf = digits.substring(0, sigCount).toCharArray();
        int carry = roundUp ? 1 : 0;
        for (int i = buf.length - 1; i >= 0 && carry > 0; i--) {
            int d = (buf[i] - '0') + carry;
            if (d == 10) {
                buf[i] = '0';
                carry = 1;
            } else {
                buf[i] = (char) ('0' + d);
                carry = 0;
            }
        }
        if (carry > 0) {
            // 999...9 -> 1000...0
            return new Object[]{"1" + "0".repeat(sigCount - 1), exp + 1};
        }
        return new Object[]{new String(buf), exp};
    }

    private static String formatFixed(Object arg, Object[] ps, boolean at) {
        BigDecimal bd = toBigDecimal(arg);
        if (bd == null) return formatAtom(arg, false);
        Integer w = optIntParam(ps, 0);
        Integer d = optIntParam(ps, 1);
        int k = intParam(ps, 2, 0);
        Character overflowChar = optCharParam(ps, 3);
        char padChar = charParam(ps, 4, ' ');
        return formatFixedBD(bd, w, d, k, overflowChar, padChar, at);
    }

    private static String formatFixedBD(BigDecimal bd, Integer w, Integer d, int k, Character overflowChar, char padChar, boolean at) {
        DecParts dp = splitDecimal(bd, k);
        String sign = dp.neg ? "-" : (at ? "+" : "");

        if (d != null) {
            return formatFixedWithD(dp, sign, w, d, overflowChar, padChar);
        }
        // d is omitted: choose d to fit width w if w is given, else natural representation
        if (w == null) {
            String body = renderFixedExact(dp);
            return sign + body;
        }
        // w is given, d is omitted (CL ANSI 22.3.3.1):
        // Determine how many digits fit after decimal point
        int avail = w - sign.length() - 1; // minus sign and '.'
        int intLen = dp.isZero ? 0 : Math.max(0, dp.exp);
        if (intLen > 0) {
            int maxFrac = Math.max(0, avail - intLen);
            String res = formatFixedWithD(dp, sign, w, maxFrac, null, padChar);
            // If rounding carried intLen up by 1 and maxFrac > 0, retry with maxFrac - 1
            if (res.length() > w && maxFrac > 0) {
                res = formatFixedWithD(dp, sign, w, maxFrac - 1, null, padChar);
            }
            // Strip redundant trailing zeros when d was omitted (keep at least 1 digit after '.' if fits or natural)
            res = trimTrailingZerosFixed(dp, sign, w, maxFrac, padChar);
            if (res.length() > w && overflowChar != null) {
                return String.valueOf(overflowChar).repeat(w);
            }
            return res;
        } else {
            // |x| < 1: leading zero is optional if omitting it allows fitting in w
            int maxFracWithZero = avail - 1;
            int maxFracNoZero = avail;
            int leadingZeros = dp.isZero ? 0 : -dp.exp;
            int naturalFrac = dp.isZero ? 1 : (leadingZeros + dp.digits.length());
            // Try with leading 0 first if natural fits
            if (sign.length() + 2 + naturalFrac <= w) {
                String s = formatFixedWithD(dp, sign, w, naturalFrac, null, padChar);
                if (s.length() <= w) return s;
            }
            // Try without leading 0 if natural fits
            if (sign.length() + 1 + naturalFrac <= w) {
                String s = formatFixedWithDNoTrim(dp, sign, w, naturalFrac, padChar, false);
                if (s.length() <= w) return s;
            }
            // Need to round to fit width w
            int targetD = Math.max(0, maxFracNoZero);
            if (maxFracWithZero >= 1 && targetD > 0) {
                // Check if rounding at maxFracWithZero gives a cleaner fit with leading zero
                String withZ = formatFixedWithDNoTrim(dp, sign, w, maxFracWithZero, padChar, true);
                String withoutZ = formatFixedWithDNoTrim(dp, sign, w, maxFracNoZero, padChar, false);
                // Prefer withoutZ if it keeps more significant digits (CLtL f-tests lines 221, 223, 226, 228!)
                // Wait: compare lines 221-223: ~4f -0.0099 -> "-.01" (2 frac digits, no leading 0),
                // ~5f -0.0099 -> "-0.01" (with leading 0 because 3 frac digits rounds 0.0099 to 0.010 -> strips to .01 -> 0.01 fits in 5!)
                // ~6f -0.0099 -> "-.0099" (4 frac digits, no leading 0!)
                String trimmedWithoutZ = trimOmittedD(dp, sign, maxFracNoZero, w, padChar);
                if (trimmedWithoutZ != null) return trimmedWithoutZ;
                return withoutZ.length() <= w ? withoutZ : withZ;
            }
            String trimmed = trimOmittedD(dp, sign, targetD, w, padChar);
            if (trimmed != null) return trimmed;
            return formatFixedWithD(dp, sign, w, Math.max(0, targetD), overflowChar, padChar);
        }
    }

    private static String trimOmittedD(DecParts dp, String sign, int maxFracNoZero, int w, char padChar) {
        if (dp.isZero) {
            String s = sign + "0.0";
            if (s.length() <= w) return padLeft(s, w, padChar);
            s = sign + "0.";
            return padLeft(s, w, padChar);
        }
        // Round to maxFracNoZero decimal places (at least 1 fractional digit for |x| < 1)
        int dTry = Math.max(1, maxFracNoZero);
        int sigCount = dp.exp + dTry;
        if (sigCount < 0) {
            // Rounds to 0 -> "0." (or "-0.")
            String s = sign + "0.";
            return s.length() <= w ? padLeft(s, w, padChar) : s;
        }
        Object[] rr = roundDigits(dp.digits, dp.exp, sigCount);
        String rd = (String) rr[0];
        int re = (Integer) rr[1];
        if (rd.equals("0")) {
            String s = sign + "0.";
            return s.length() <= w ? padLeft(s, w, padChar) : s;
        }
        if (re > 0) {
            // Carried into integer part (e.g. 0.99 -> 1.)
            String intPart = rd.substring(0, Math.min(re, rd.length())) + "0".repeat(Math.max(0, re - rd.length()));
            String fracPart = re < rd.length() ? stripRightZeros(rd.substring(re)) : "";
            String s = sign + intPart + "." + fracPart;
            if (s.length() > w && !fracPart.isEmpty()) {
                // Trim fracPart to fit
                int keep = Math.max(0, w - sign.length() - intPart.length() - 1);
                fracPart = fracPart.substring(0, Math.min(keep, fracPart.length()));
                s = sign + intPart + "." + fracPart;
            }
            return padLeft(s, w, padChar);
        }
        // Still < 1: re <= 0
        String frac = "0".repeat(-re) + rd;
        frac = stripRightZeros(frac);
        if (frac.isEmpty()) {
            String s = sign + "0.";
            return padLeft(s, w, padChar);
        }
        // Include leading 0 if it fits in w!
        String withZero = sign + "0." + frac;
        if (withZero.length() <= w) return padLeft(withZero, w, padChar);
        String noZero = sign + "." + frac;
        return padLeft(noZero, w, padChar);
    }

    private static String trimTrailingZerosFixed(DecParts dp, String sign, int w, int maxFrac, char padChar) {
        int sigCount = dp.exp + maxFrac;
        Object[] rr = roundDigits(dp.digits, dp.exp, sigCount);
        String rd = (String) rr[0];
        int re = (Integer) rr[1];
        String intPart = rd.substring(0, Math.min(re, rd.length())) + "0".repeat(Math.max(0, re - rd.length()));
        String fracPart = re < rd.length() ? stripRightZeros(rd.substring(re)) : "";
        // If rounding bumped intPart length and we still exceed w, re-round with 1 fewer frac digit
        if (sign.length() + intPart.length() + 1 + fracPart.length() > w && maxFrac > 0) {
            return trimTrailingZerosFixed(dp, sign, w, maxFrac - 1, padChar);
        }
        if (fracPart.isEmpty() && sign.length() + intPart.length() + 2 <= w) {
            fracPart = "0";
        }
        String s = sign + intPart + "." + fracPart;
        return padLeft(s, w, padChar);
    }

    private static String stripRightZeros(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == '0') end--;
        return s.substring(0, end);
    }

    private static String renderFixedExact(DecParts dp) {
        if (dp.isZero) return "0.0";
        if (dp.exp <= 0) {
            return "0." + "0".repeat(-dp.exp) + dp.digits;
        }
        if (dp.exp >= dp.digits.length()) {
            return dp.digits + "0".repeat(dp.exp - dp.digits.length()) + ".0";
        }
        return dp.digits.substring(0, dp.exp) + "." + dp.digits.substring(dp.exp);
    }

    private static String formatFixedWithD(DecParts dp, String sign, Integer w, int d, Character overflowChar, char padChar) {
        String s = formatFixedWithDNoTrim(dp, sign, w, d, padChar, true);
        if (w != null && s.length() > w) {
            // Try omitting leading 0 if integer part is "0" and d > 0
            String noZ = formatFixedWithDNoTrim(dp, sign, w, d, padChar, false);
            if (noZ.length() <= w || (d > 0 && noZ.length() < s.length())) {
                s = noZ;
            }
        }
        if (w != null && s.length() > w && overflowChar != null) {
            return String.valueOf(overflowChar).repeat(w);
        }
        return w != null ? padLeft(s, w, padChar) : s;
    }

    private static String formatFixedWithDNoTrim(DecParts dp, String sign, Integer w, int d, char padChar, boolean allowLeadingZero) {
        String intPart;
        String fracPart;
        if (dp.isZero) {
            intPart = (allowLeadingZero || d == 0) ? "0" : "";
            fracPart = "0".repeat(d);
        } else {
            int sigCount = dp.exp + d;
            if (sigCount < 0) {
                intPart = (allowLeadingZero || d == 0) ? "0" : "";
                fracPart = "0".repeat(d);
            } else {
                Object[] rr = roundDigits(dp.digits, dp.exp, sigCount);
                String rd = (String) rr[0];
                int re = (Integer) rr[1];
                if (rd.equals("0")) {
                    intPart = (allowLeadingZero || d == 0) ? "0" : "";
                    fracPart = "0".repeat(d);
                } else if (re <= 0) {
                    intPart = (allowLeadingZero || d == 0) ? "0" : "";
                    String full = "0".repeat(-re) + rd;
                    if (full.length() < d) full = full + "0".repeat(d - full.length());
                    fracPart = full.substring(0, d);
                } else {
                    intPart = rd.substring(0, Math.min(re, rd.length())) + "0".repeat(Math.max(0, re - rd.length()));
                    String rem = re < rd.length() ? rd.substring(re) : "";
                    if (rem.length() < d) rem = rem + "0".repeat(d - rem.length());
                    fracPart = rem.substring(0, d);
                }
            }
        }
        String res = sign + intPart + "." + fracPart;
        return w != null ? padLeft(res, w, padChar) : res;
    }

    private static String formatExponential(Object arg, Object[] ps, boolean at) {
        BigDecimal bd = toBigDecimal(arg);
        if (bd == null) return formatAtom(arg, false);
        Integer w = optIntParam(ps, 0);
        Integer d = optIntParam(ps, 1);
        Integer e = optIntParam(ps, 2);
        int k = intParam(ps, 3, 1);
        Character overflowChar = optCharParam(ps, 4);
        char padChar = charParam(ps, 5, ' ');
        char expChar = charParam(ps, 6, 'E');
        return formatExponentialBD(bd, w, d, e, k, overflowChar, padChar, expChar, at);
    }

    private static String formatExponentialBD(
            BigDecimal bd, Integer w, Integer d, Integer e, int k,
            Character overflowChar, char padChar, char expChar, boolean at) {
        DecParts dp = splitDecimal(bd, 0);
        String sign = dp.neg ? "-" : (at ? "+" : "");

        // Exponent for 0.0 is 0
        int rawExp = dp.isZero ? 0 : (dp.exp - k);
        int sigDigits;
        if (d == null) {
            if (dp.isZero) {
                sigDigits = (w != null && w <= 5) ? 0 : 1;
            } else {
                sigDigits = dp.digits.length();
            }
        } else {
            if (k <= 0) sigDigits = d + k;
            else sigDigits = d + 1;
        }

        String mantDigits;
        int finalExp;
        if (dp.isZero) {
            mantDigits = "0".repeat(Math.max(1, sigDigits));
            finalExp = 0;
        } else if (sigDigits <= 0) {
            mantDigits = "0";
            finalExp = dp.exp - k;
        } else {
            Object[] rr = roundDigits(dp.digits, dp.exp, sigDigits);
            mantDigits = (String) rr[0];
            int newExp = (Integer) rr[1];
            finalExp = newExp - k;
        }

        String expSign = finalExp < 0 ? "-" : "+";
        String expStr = Integer.toString(Math.abs(finalExp));
        if (e != null) {
            if (expStr.length() > e) {
                if (overflowChar != null && w != null) {
                    return String.valueOf(overflowChar).repeat(w);
                }
            } else {
                expStr = "0".repeat(e - expStr.length()) + expStr;
            }
        }
        String expPart = expChar + expSign + expStr;

        String intPart;
        String fracPart;
        if (dp.isZero) {
            int fracCount;
            if (d != null) {
                fracCount = d;
            } else if (w != null) {
                // Fit within w: e.g. ~5E 0.0 -> "0.E+0", ~6E 0.0 -> "0.0E+0"
                int rem = w - sign.length() - 2 - expPart.length();
                fracCount = Math.max(0, Math.min(1, rem));
            } else {
                fracCount = 1;
            }
            intPart = "0";
            fracPart = "0".repeat(fracCount);
        } else if (k <= 0) {
            int leadZeros = -k;
            int fracCount = (d != null) ? d : (leadZeros + mantDigits.length());
            intPart = "0";
            String rawFrac = "0".repeat(leadZeros) + (sigDigits > 0 ? mantDigits : "");
            if (rawFrac.length() < fracCount) rawFrac += "0".repeat(fracCount - rawFrac.length());
            fracPart = rawFrac.substring(0, fracCount);
        } else {
            int intCount = k;
            int fracCount = (d != null) ? Math.max(0, d - k + 1) : Math.max(1, mantDigits.length() - k);
            String padded = mantDigits;
            if (padded.length() < intCount + fracCount) {
                padded = padded + "0".repeat(intCount + fracCount - padded.length());
            }
            intPart = padded.substring(0, intCount);
            fracPart = padded.substring(intCount, intCount + fracCount);
        }

        String res = sign + intPart + "." + fracPart + expPart;
        if (w != null && res.length() > w && intPart.equals("0") && k <= 0 && !fracPart.isEmpty()) {
            // Leading zero may be omitted if it allows fitting in w
            String noZ = sign + "." + fracPart + expPart;
            if (noZ.length() <= w) res = noZ;
        }
        if (w != null && res.length() > w && overflowChar != null) {
            return String.valueOf(overflowChar).repeat(w);
        }
        return w != null ? padLeft(res, w, padChar) : res;
    }

    private static String formatGeneral(Object arg, Object[] ps, boolean at) {
        BigDecimal bd = toBigDecimal(arg);
        if (bd == null) return formatAtom(arg, false);
        Integer w = optIntParam(ps, 0);
        Integer d = optIntParam(ps, 1);
        Integer e = optIntParam(ps, 2);
        int k = intParam(ps, 3, 1);
        Character overflowChar = optCharParam(ps, 4);
        char padChar = charParam(ps, 5, ' ');
        char expChar = charParam(ps, 6, 'E');

        DecParts dp = splitDecimal(bd, 0);
        int n = dp.isZero ? 0 : dp.exp;
        int ee = (e != null) ? (e + 2) : 4;
        Integer ww = (w != null) ? (w - ee) : null;
        int q = dp.isZero ? 1 : dp.digits.length();
        int dd = (d != null) ? d : Math.max(q, Math.min(n, 7));
        int df = dd - n;

        if (df >= 0 && df <= dd) {
            String fixed = formatFixedBD(bd, ww, df, 0, overflowChar, padChar, at);
            // If fixed overflowed ww and overflowChar != null, fill full w
            if (w != null && overflowChar != null && fixed.equals(String.valueOf(overflowChar).repeat(Math.max(0, ww)))) {
                return String.valueOf(overflowChar).repeat(w);
            }
            return fixed + " ".repeat(ee);
        }
        return formatExponentialBD(bd, w, d, e, k, overflowChar, padChar, expChar, at);
    }

    private static String formatMonetary(Object arg, Object[] ps, boolean colon, boolean at) {
        BigDecimal bd = toBigDecimal(arg);
        if (bd == null) return formatAtom(arg, false);
        int d = intParam(ps, 0, 2);
        int n = intParam(ps, 1, 1);
        int w = intParam(ps, 2, 0);
        char padChar = charParam(ps, 3, ' ');

        boolean neg = bd.signum() < 0;
        String sign = neg ? "-" : (at ? "+" : "");
        BigDecimal rounded = bd.abs().setScale(d, RoundingMode.HALF_UP);
        String plain = rounded.toPlainString();
        int dot = plain.indexOf('.');
        String intPart = dot >= 0 ? plain.substring(0, dot) : plain;
        String fracPart = dot >= 0 ? plain.substring(dot + 1) : "";
        if (intPart.length() < n) {
            intPart = "0".repeat(n - intPart.length()) + intPart;
        }
        String numBody = d > 0 ? (intPart + "." + fracPart) : intPart;
        int totalLen = sign.length() + numBody.length();
        int padLen = Math.max(0, w - totalLen);
        String pad = String.valueOf(padChar).repeat(padLen);
        return colon ? (sign + pad + numBody) : (pad + sign + numBody);
    }

    // ========================================================================
    // Character & Case Conversion
    // ========================================================================

    private static String formatChar(Object arg, boolean colon, boolean at) {
        char c;
        if (arg instanceof Character ch) c = ch;
        else if (arg instanceof Number n) c = (char) n.intValue();
        else return formatAtom(arg, false);

        if (at) {
            return switch (c) {
                case '\n' -> "\\newline";
                case ' ' -> "\\space";
                case '\t' -> "\\tab";
                case '\b' -> "\\backspace";
                case '\f' -> "\\formfeed";
                case '\r' -> "\\return";
                default -> "\\" + c;
            };
        }
        if (colon) {
            if (c < 32) {
                return switch (c) {
                    case '\n' -> "Newline";
                    case '\t' -> "Tab";
                    case '\b' -> "Backspace";
                    case '\f' -> "Page";
                    case '\r' -> "Return";
                    default -> "Control-" + (char) (c + '@');
                };
            }
            if (c == ' ') return "Space";
            if (c == 127) return "Rubout";
            return String.valueOf(c);
        }
        return String.valueOf(c);
    }

    private static String convertCase(String s, boolean colon, boolean at) {
        if (!colon && !at) {
            return s.toLowerCase(Locale.ROOT);
        }
        if (colon && at) {
            return s.toUpperCase(Locale.ROOT);
        }
        if (at) {
            // ~@(...): capitalize first alphanumeric char, lowercase rest
            StringBuilder sb = new StringBuilder(s.length());
            boolean done = false;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (!done && Character.isLetterOrDigit(c)) {
                    sb.append(Character.toUpperCase(c));
                    done = true;
                } else {
                    sb.append(Character.toLowerCase(c));
                }
            }
            return sb.toString();
        }
        // ~:(...): capitalize every word (CLtL 18.3: word = contiguous alphanumeric chars)
        StringBuilder sb = new StringBuilder(s.length());
        boolean inWord = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(inWord ? Character.toLowerCase(c) : Character.toUpperCase(c));
                inWord = true;
            } else {
                sb.append(c);
                inWord = false;
            }
        }
        return sb.toString();
    }
}
