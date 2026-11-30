package clojure.lang;

import java.io.IOException;
import java.io.PushbackReader;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Clean-room clojure.lang.Compiler static bridge exposing standard Clojure compiler vars and entry points.
 */
public final class Compiler {
    public static final cljl.Var LOADER = cljl.Compiler.LOADER;
    public static final cljl.Var LOCAL_ENV = cljl.Compiler.LOCAL_ENV;
    public static final cljl.Var METHOD = cljl.Compiler.METHOD;
    public static final cljl.Var CLEAR_SITES = cljl.Compiler.CLEAR_SITES;
    public static final cljl.Var LINE = cljl.Compiler.LINE;
    public static final cljl.Var COLUMN = cljl.Compiler.COLUMN;
    public static final cljl.Var SOURCE = cljl.Compiler.SOURCE;
    public static final cljl.Var SOURCE_PATH = cljl.Compiler.SOURCE_PATH;
    public static final cljl.Var COMPILE_FILES = cljl.RT.COMPILE_FILES;
    public static final cljl.Var COMPILE_PATH = cljl.RT.COMPILE_PATH;
    public static final cljl.Var COMPILER_OPTIONS = cljl.RT.COMPILER_OPTIONS;
    public static final cljl.lang.PersistentHashMap CHAR_MAP = cljl.Compiler.CHAR_MAP;
    public static final cljl.lang.PersistentHashMap specials = cljl.Compiler.specials;

    public static boolean isSpecial(Object sym) {
        return sym instanceof cljl.Symbol s && cljl.Compiler.isSpecial(s);
    }

    public static Object macroexpand1(Object form) {
        return cljl.Compiler.macroexpand1(form);
    }

    public static Object macroexpand(Object form) {
        return cljl.Compiler.macroexpand(form);
    }

    public static class CompilerException extends RuntimeException implements IExceptionInfo {
        private static final long serialVersionUID = 1L;
        public final String source;
        public final int line;
        public final int column;
        public final cljl.lang.PersistentHashMap data;

        public CompilerException(String source, int line, Throwable cause) {
            this(source, line, 0, cljl.Keyword.intern("compile-syntax-check"), cause);
        }

        public CompilerException(String source, int line, int column, cljl.Keyword phase, Throwable cause) {
            super("Syntax error compiling at (" + source + ":" + line + ":" + column + ")"
                    + (cause != null && cause.getMessage() != null ? ": " + cause.getMessage() : ""), cause);
            this.source = source;
            this.line = line;
            this.column = column;
            cljl.lang.PersistentHashMap m = cljl.lang.PersistentHashMap.EMPTY
                    .assoc(cljl.Keyword.intern("clojure.error", "phase"), phase != null ? phase : cljl.Keyword.intern("compile-syntax-check"));
            if (source != null) m = m.assoc(cljl.Keyword.intern("clojure.error", "source"), source);
            if (line > 0) m = m.assoc(cljl.Keyword.intern("clojure.error", "line"), Long.valueOf(line));
            if (column > 0) m = m.assoc(cljl.Keyword.intern("clojure.error", "column"), Long.valueOf(column));
            this.data = m;
        }

        public CompilerException(String message, Throwable cause) {
            super(message, cause);
            this.source = null;
            this.line = -1;
            this.column = -1;
            this.data = cljl.lang.PersistentHashMap.EMPTY
                    .assoc(cljl.Keyword.intern("clojure.error", "phase"), cljl.Keyword.intern("compile-syntax-check"));
        }

        @Override
        public IPersistentMap getData() {
            return data;
        }
    }

    private Compiler() {}

    public static Object eval(Object form) {
        cljl.RT.ensureInit();
        return cljl.Compiler.eval(form);
    }

    public static Object load(Reader r) {
        return load(r, null, "NO_SOURCE_FILE");
    }

    public static Object load(Reader r, String sourcePath, String sourceName) {
        cljl.RT.ensureInit();
        try {
            StringBuilder sb = new StringBuilder();
            char[] buf = new char[4096];
            int n;
            while ((n = r.read(buf)) != -1) sb.append(buf, 0, n);
            return cljl.Compiler.load(sb.toString(), sourcePath != null ? sourcePath : sourceName);
        } catch (IOException e) {
            throw cljl.RT.sneakyThrow(e);
        }
    }

    public static Object loadFile(String fileName) throws IOException {
        cljl.RT.ensureInit();
        String src = Files.readString(Path.of(fileName));
        return cljl.Compiler.load(src, fileName);
    }

    public static String munge(String name) {
        return cljl.Compiler.munge(name);
    }

    public static String demunge(String mungedName) {
        return cljl.Compiler.demunge(mungedName);
    }
}
