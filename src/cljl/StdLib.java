package cljl;

import cljl.lang.*;
import java.io.*;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lazily initialized standard library namespaces:
 * clojure.string, clojure.set, clojure.walk, clojure.edn, clojure.java.io, clojure.test.
 * Loading happens only on demand so cold startup never pays for unused namespaces.
 */
public final class StdLib {

    private static final Set<String> LOADED = ConcurrentHashMap.newKeySet();

    private static final Object NOT_FOUND = new Object();

    private static final Keyword K_APPEND = Keyword.intern("append");
    private static final Keyword K_TEST = Keyword.intern("test");
    private static final Keyword K_PASS = Keyword.intern("pass");
    private static final Keyword K_FAIL = Keyword.intern("fail");
    private static final Keyword K_ERROR = Keyword.intern("error");
    private static final Keyword K_TYPE = Keyword.intern("type");
    private static final Keyword K_ONCE = Keyword.intern("once");
    private static final Keyword K_EACH = Keyword.intern("each");
    private static final Keyword K_ONCE_FIXTURES = Keyword.intern("clojure.test", "once-fixtures");
    private static final Keyword K_EACH_FIXTURES = Keyword.intern("clojure.test", "each-fixtures");
    private static final Keyword K_BEGIN_TEST_NS = Keyword.intern("begin-test-ns");
    private static final Keyword K_END_TEST_NS = Keyword.intern("end-test-ns");
    private static final Keyword K_BEGIN_TEST_VAR = Keyword.intern("begin-test-var");
    private static final Keyword K_END_TEST_VAR = Keyword.intern("end-test-var");
    private static final Keyword K_SUMMARY = Keyword.intern("summary");
    private static final Keyword K_NS = Keyword.intern("ns");
    private static final Keyword K_VAR = Keyword.intern("var");
    private static final Keyword K_MESSAGE = Keyword.intern("message");
    private static final Keyword K_EXPECTED = Keyword.intern("expected");
    private static final Keyword K_ACTUAL = Keyword.intern("actual");
    private static final Keyword K_FILE = Keyword.intern("file");
    private static final Keyword K_LINE = Keyword.intern("line");
    private static final Keyword K_DOC = Keyword.intern("doc");

    private static final Fn KW_KEYS_FN = new StdFn1(13, "kw-keys");
    private static final Fn STR_KEYS_FN = new StdFn1(15, "str-keys");
    private static final Fn POSTWALK_DEMO_FN = new StdFn1(17, "postwalk-demo-fn");
    private static final Fn PREWALK_DEMO_FN = new StdFn1(19, "prewalk-demo-fn");
    private static final Fn IDENTITY_FN = new StdFn1(21, "id");
    private static final Fn DEFAULT_FIXTURE_FN = new StdFn1(40, "default-fixture");

    private static volatile Var testCountersVar;
    private static volatile Var testVarsVar;
    private static volatile Var testContextsVar;
    private static volatile Var testOutVar;
    private static volatile Var testReportVar;
    private static volatile Fn composeFixturesFn;
    private static volatile Fn joinFixturesFn;
    private static volatile Fn testVarFn;
    private static volatile Fn testVarsFn;
    private static volatile Fn testAllVarsFn;
    private static volatile Fn testNsFn;

    private static final class StdFn0 extends Fn.NamedFn {
        private final int id;
        StdFn0(int id, String name) { super(name); this.id = id; }
        @Override public Object invoke() { return call0(id); }
    }

    private static final class StdFn1 extends Fn.NamedFn {
        private final int id;
        StdFn1(int id, String name) { super(name); this.id = id; }
        @Override public Object invoke(Object a) { return call1(id, a); }
    }

    private static final class StdFn2 extends Fn.NamedFn {
        private final int id;
        StdFn2(int id, String name) { super(name); this.id = id; }
        @Override public Object invoke(Object a, Object b) { return call2(id, a, b); }
    }

    private static final class StdFn3 extends Fn.NamedFn {
        private final int id;
        StdFn3(int id, String name) { super(name); this.id = id; }
        @Override public Object invoke(Object a, Object b, Object c) { return call3(id, a, b, c); }
    }

    private static final class StdFn01 extends Fn.NamedFn {
        private final int id0, id1;
        StdFn01(int id0, int id1, String name) { super(name); this.id0 = id0; this.id1 = id1; }
        @Override public Object invoke() { return call0(id0); }
        @Override public Object invoke(Object a) { return call1(id1, a); }
    }

    private static final class StdFn12 extends Fn.NamedFn {
        private final int id1, id2;
        StdFn12(int id1, int id2, String name) { super(name); this.id1 = id1; this.id2 = id2; }
        @Override public Object invoke(Object a) { return call1(id1, a); }
        @Override public Object invoke(Object a, Object b) { return call2(id2, a, b); }
    }

    private static final class StdFn23 extends Fn.NamedFn {
        private final int id2, id3;
        StdFn23(int id2, int id3, String name) { super(name); this.id2 = id2; this.id3 = id3; }
        @Override public Object invoke(Object a, Object b) { return call2(id2, a, b); }
        @Override public Object invoke(Object a, Object b, Object c) { return call3(id3, a, b, c); }
    }

    private static final class StdFnV extends Fn.NamedFn {
        private final int id;
        StdFnV(int id, String name) { super(name); this.id = id; }
        @Override public Object invokeVarargs(Object[] args) { return callV(id, args); }
    }

    private static final class WalkInnerFn extends Fn.NamedFn {
        private final boolean post;
        private final Fn f;
        WalkInnerFn(boolean post, Fn f) {
            super(post ? "postwalk-inner" : "prewalk-inner");
            this.post = post;
            this.f = f;
        }
        @Override public Object invoke(Object x) { return post ? postwalkImpl(f, x) : prewalkImpl(f, x); }
    }

    private static final class ReplaceInnerFn extends Fn.NamedFn {
        private final Object smap;
        ReplaceInnerFn(String name, Object smap) { super(name); this.smap = smap; }
        @Override public Object invoke(Object x) {
            Object v = RT.get(smap, x, NOT_FOUND);
            return v == NOT_FOUND ? x : v;
        }
    }

    private static final class MacroexpandAllFn extends Fn.NamedFn {
        private final Fn mxFn;
        MacroexpandAllFn(Fn mxFn) { super("mx-all"); this.mxFn = mxFn; }
        @Override public Object invoke(Object x) {
            return x instanceof ISeq && mxFn != null ? mxFn.invoke(x) : x;
        }
    }

    private static final class IncCounterFn extends Fn.NamedFn {
        private final Object key;
        IncCounterFn(Object key) { super("inc-c"); this.key = key; }
        @Override public Object invoke(Object m) {
            IPersistentMap pm = (IPersistentMap) m;
            long cur = Numbers.toLong(pm.valAt(key, 0L));
            return pm.assoc(key, cur + 1L);
        }
    }

    private static final class InnerFixtureFn extends Fn.NamedFn {
        private final Fn f2;
        private final Object g;
        InnerFixtureFn(Fn f2, Object g) { super("inner-fixture"); this.f2 = f2; this.g = g; }
        @Override public Object invoke() { return f2.invoke(g); }
    }

    private static final class ComposedFixtureFn extends Fn.NamedFn {
        private final Fn f1;
        private final Fn f2;
        ComposedFixtureFn(Fn f1, Fn f2) { super("composed-fixture"); this.f1 = f1; this.f2 = f2; }
        @Override public Object invoke(Object g) { return f1.invoke(new InnerFixtureFn(f2, g)); }
    }

    private static final class RunNsVarsFn extends Fn.NamedFn {
        private final Fn eachFixture;
        private final List<Var> vars;
        RunNsVarsFn(Fn eachFixture, List<Var> vars) {
            super("run-ns-vars");
            this.eachFixture = eachFixture;
            this.vars = vars;
        }
        @Override public Object invoke() {
            for (Var v : vars) {
                if (RT.truthy(v.meta().valAt(K_TEST))) {
                    eachFixture.invoke(new RunOneVarFn(v));
                }
            }
            return null;
        }
    }

    private static final class RunOneVarFn extends Fn.NamedFn {
        private final Var v;
        RunOneVarFn(Var v) { super("run-one-var"); this.v = v; }
        @Override public Object invoke() { return testVarFn.invoke(v); }
    }

    private StdLib() {}

    public static boolean ensureLoaded(String nsName) {
        if (nsName == null) return false;
        if (LOADED.contains(nsName)) return true;
        return switch (nsName) {
            case "clojure.string" -> { initString(); yield true; }
            case "clojure.set" -> { initSet(); yield true; }
            case "clojure.walk" -> { initWalk(); yield true; }
            case "clojure.edn" -> { initEdn(); yield true; }
            case "clojure.java.io" -> { initJavaIo(); yield true; }
            case "clojure.test" -> { initTest(); yield true; }
            case "clojure.repl" -> { initRepl(); yield true; }
            default -> StdLibMore.ensureLoaded(nsName);
        };
    }

    private static synchronized void initString() {
        if (LOADED.contains("clojure.string")) return;
        Namespace ns = Namespace.findOrCreate("clojure.string");

        ns.intern("blank?", new StdFn1(0, "blank?"));
        ns.intern("capitalize", new StdFn1(1, "capitalize"));
        ns.intern("ends-with?", new StdFn2(0, "ends-with?"));
        ns.intern("starts-with?", new StdFn2(1, "starts-with?"));
        ns.intern("includes?", new StdFn2(2, "includes?"));
        ns.intern("index-of", new StdFn23(26, 3, "index-of"));
        ns.intern("last-index-of", new StdFn23(27, 4, "last-index-of"));
        ns.intern("join", new StdFn12(54, 22, "join"));
        ns.intern("lower-case", new StdFn1(2, "lower-case"));
        ns.intern("upper-case", new StdFn1(3, "upper-case"));
        ns.intern("reverse", new StdFn1(4, "reverse"));
        ns.intern("trim", new StdFn1(5, "trim"));
        ns.intern("triml", new StdFn1(6, "triml"));
        ns.intern("trimr", new StdFn1(7, "trimr"));
        ns.intern("trim-newline", new StdFn1(8, "trim-newline"));
        ns.intern("split", new StdFn23(28, 5, "split"));
        ns.intern("split-lines", new StdFn1(9, "split-lines"));
        ns.intern("replace", new StdFn3(0, "replace"));
        ns.intern("replace-first", new StdFn3(1, "replace-first"));
        ns.intern("escape", new StdFn2(3, "escape"));
        ns.intern("re-quote-replacement", new StdFn1(10, "re-quote-replacement"));

        LOADED.add("clojure.string");
    }

    private static String joinStrings(String sep, Object coll) {
        if (coll instanceof LongRange lr) {
            int n = lr.count();
            StringBuilder sb = new StringBuilder(n * (sep.length() + 4));
            long v = lr.start;
            long step = lr.step;
            for (int i = 0; i < n; i++) {
                if (i > 0) sb.append(sep);
                sb.append(v);
                v += step;
            }
            return sb.toString();
        }
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        ISeq s = RT.seq(coll);
        while (s != null) {
            if (s instanceof IChunkedSeq cs) {
                IChunk c = cs.chunkedFirst();
                int n = c.count();
                if (c instanceof ArrayChunk ac && ac.array instanceof Object[] arr) {
                    int off = ac.off;
                    for (int i = 0; i < n; i++) {
                        if (!first) sb.append(sep);
                        first = false;
                        Object item = arr[off + i];
                        if (item != null) sb.append(item);
                    }
                } else {
                    for (int i = 0; i < n; i++) {
                        if (!first) sb.append(sep);
                        first = false;
                        Object item = c.nth(i);
                        if (item != null) sb.append(item);
                    }
                }
                s = cs.chunkedNext();
            } else {
                if (!first) sb.append(sep);
                first = false;
                Object item = s.first();
                if (item != null) sb.append(item);
                s = s.next();
            }
        }
        return sb.toString();
    }

    private static synchronized void initSet() {
        if (LOADED.contains("clojure.set")) return;
        Namespace ns = Namespace.findOrCreate("clojure.set");

        ns.intern("union", new StdFnV(0, "union"));
        ns.intern("intersection", new StdFnV(1, "intersection"));
        ns.intern("difference", new StdFnV(2, "difference"));
        ns.intern("select", new StdFn2(4, "select"));
        ns.intern("subset?", new StdFn2(5, "subset?"));
        ns.intern("superset?", new StdFn2(6, "superset?"));
        ns.intern("map-invert", new StdFn1(11, "map-invert"));
        ns.intern("rename-keys", new StdFn2(7, "rename-keys"));
        ns.intern("project", new StdFn2(8, "project"));
        ns.intern("rename", new StdFn2(9, "rename"));
        ns.intern("index", new StdFn2(10, "index"));
        ns.intern("join", new StdFn23(29, 6, "join"));

        LOADED.add("clojure.set");
    }

    private static Object joinImpl(Object xrel, Object yrel, Object km) {
        if (RT.seq(xrel) == null || RT.seq(yrel) == null) return PersistentHashSet.EMPTY;
        Set<Object> xKeys = new LinkedHashSet<>();
        for (ISeq s = RT.keys(RT.first(xrel)); s != null; s = s.next()) xKeys.add(s.first());
        Set<Object> yKeys = new LinkedHashSet<>();
        for (ISeq s = RT.keys(RT.first(yrel)); s != null; s = s.next()) yKeys.add(s.first());
        Map<Object, Object> keyMap = new LinkedHashMap<>();
        if (km != null) {
            for (ISeq s = RT.seq(km); s != null; s = s.next()) {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
                keyMap.put(e.getKey(), e.getValue());
            }
        } else {
            for (Object k : xKeys) if (yKeys.contains(k)) keyMap.put(k, k);
        }
        Set<Object> xJoinKeys = keyMap.keySet();
        Set<Object> yJoinKeys = new LinkedHashSet<>(keyMap.values());
        Map<Object, List<Object>> idx = new LinkedHashMap<>();
        for (ISeq s = RT.seq(yrel); s != null; s = s.next()) {
            Object yr = s.first();
            Object yk = selectKeysSet(yr, yJoinKeys);
            idx.computeIfAbsent(yk, k -> new ArrayList<>()).add(yr);
        }
        PersistentHashSet.TransientHashSet out = PersistentHashSet.EMPTY.asTransient();
        for (ISeq s = RT.seq(xrel); s != null; s = s.next()) {
            Object xr = s.first();
            PersistentHashMap.TransientHashMap lookup = PersistentHashMap.EMPTY.asTransient();
            for (Map.Entry<Object, Object> e : keyMap.entrySet()) {
                if (RT.contains(xr, e.getKey())) lookup = lookup.assoc(e.getValue(), RT.get(xr, e.getKey()));
            }
            List<Object> matches = idx.get(lookup.persistent());
            if (matches != null) {
                for (Object yr : matches) {
                    Object merged = xr;
                    for (ISeq ys = RT.seq(yr); ys != null; ys = ys.next()) {
                        Map.Entry<?, ?> me = (Map.Entry<?, ?>) ys.first();
                        merged = RT.assoc(merged, me.getKey(), me.getValue());
                    }
                    out = out.conj(merged);
                }
            }
        }
        return out.persistent();
    }

    private static Set<Object> toKeySet(Object ks) {
        Set<Object> set = new LinkedHashSet<>();
        for (ISeq s = RT.seq(ks); s != null; s = s.next()) set.add(s.first());
        return set;
    }

    private static Object selectKeysSet(Object m, Set<Object> ks) {
        PersistentHashMap.TransientHashMap t = PersistentHashMap.EMPTY.asTransient();
        for (Object k : ks) {
            if (RT.contains(m, k)) t = t.assoc(k, RT.get(m, k));
        }
        PersistentHashMap res = t.persistent();
        if (m instanceof IMeta im && im.meta() != null) res = res.withMeta(im.meta());
        return res;
    }

    private static Object renameKeysImpl(Object m, Object kmap) {
        Object ret = m;
        List<Object[]> toAssoc = new ArrayList<>();
        for (ISeq s = RT.seq(kmap); s != null; s = s.next()) {
            Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
            Object oldk = e.getKey();
            Object newk = e.getValue();
            if (RT.contains(m, oldk)) {
                toAssoc.add(new Object[]{newk, RT.get(m, oldk)});
                ret = RT.dissoc(ret, oldk);
            }
        }
        for (Object[] pair : toAssoc) {
            ret = RT.assoc(ret, pair[0], pair[1]);
        }
        if (m instanceof IMeta im && im.meta() != null && ret instanceof IObj iobj) {
            ret = iobj.withMeta(im.meta());
        }
        return ret;
    }

    private static synchronized void initWalk() {
        if (LOADED.contains("clojure.walk")) return;
        Namespace ns = Namespace.findOrCreate("clojure.walk");

        ns.intern("walk", new StdFn3(2, "walk"));
        ns.intern("postwalk", new StdFn2(11, "postwalk"));
        ns.intern("prewalk", new StdFn2(12, "prewalk"));
        ns.intern("keywordize-keys", new StdFn1(12, "keywordize-keys"));
        ns.intern("stringify-keys", new StdFn1(14, "stringify-keys"));
        ns.intern("postwalk-demo", new StdFn1(16, "postwalk-demo"));
        ns.intern("prewalk-demo", new StdFn1(18, "prewalk-demo"));
        ns.intern("postwalk-replace", new StdFn2(13, "postwalk-replace"));
        ns.intern("prewalk-replace", new StdFn2(14, "prewalk-replace"));
        ns.intern("macroexpand-all", new StdFn1(20, "macroexpand-all"));

        LOADED.add("clojure.walk");
    }

    private static Object preserveMeta(Object orig, Object res) {
        if (orig instanceof IMeta im && im.meta() != null && res instanceof IObj iobj) {
            return iobj.withMeta(im.meta());
        }
        return res;
    }

    private static Object walkImpl(Fn inner, Fn outer, Object form) {
        if (form instanceof clojure.lang.IPersistentList || form instanceof PersistentList || form instanceof PersistentList.EmptyList) {
            List<Object> list = new ArrayList<>();
            for (ISeq s = RT.seq(form); s != null; s = s.next()) list.add(inner.invoke(s.first()));
            return outer.invoke(preserveMeta(form, PersistentList.create(list)));
        }
        if (form instanceof clojure.lang.IMapEntry me) {
            return outer.invoke(new PersistentHashMap.MapEntry(inner.invoke(me.key()), inner.invoke(me.val())));
        }
        if (form instanceof ISeq seq) {
            List<Object> list = new ArrayList<>();
            for (ISeq s = seq.seq(); s != null; s = s.next()) list.add(inner.invoke(s.first()));
            return outer.invoke(preserveMeta(form, PersistentList.create(list)));
        }
        if (form instanceof clojure.lang.IRecord) {
            Object acc = form;
            for (ISeq s = RT.seq(form); s != null; s = s.next()) {
                acc = RT.conj(acc, inner.invoke(s.first()));
            }
            return outer.invoke(preserveMeta(form, acc));
        }
        if (form instanceof clojure.lang.IPersistentCollection pc) {
            Object acc = pc.empty();
            for (ISeq s = RT.seq(form); s != null; s = s.next()) {
                acc = RT.conj(acc, inner.invoke(s.first()));
            }
            return outer.invoke(preserveMeta(form, acc));
        }
        return outer.invoke(form);
    }

    private static Object postwalkImpl(Fn f, Object form) {
        return walkImpl(new WalkInnerFn(true, f), f, form);
    }

    private static Object prewalkImpl(Fn f, Object form) {
        Object res = f.invoke(form);
        return walkImpl(new WalkInnerFn(false, f), IDENTITY_FN, res);
    }

    private static synchronized void initEdn() {
        if (LOADED.contains("clojure.edn")) return;
        Namespace ns = Namespace.findOrCreate("clojure.edn");
        ns.intern("read", new Fn.NamedFn("read") {
            @Override public Object invoke() {
                return Reader.readEdnFromStream((java.io.Reader) RT.IN.get(), true, null, null);
            }
            @Override public Object invoke(Object stream) {
                return Reader.readEdnFromStream((java.io.Reader) stream, true, null, null);
            }
            @Override public Object invoke(Object opts, Object stream) {
                return Reader.readEdnFromStream(opts instanceof Map<?, ?> m ? m : null, (java.io.Reader) stream);
            }
        });
        ns.intern("read-string", new StdFn12(55, 23, "read-string"));
        LOADED.add("clojure.edn");
    }

    private static volatile Namespace javaIoNs;

    private static synchronized void initJavaIo() {
        if (LOADED.contains("clojure.java.io")) return;
        Namespace ns = Namespace.findOrCreate("clojure.java.io");
        javaIoNs = ns;
        LOADED.add("clojure.java.io");
        ns.intern("__as-file-default", new StdFn1(22, "__as-file-default"));
        ns.intern("__as-url-default", new StdFn1(23, "__as-url-default"));
        ns.intern("__open-input-stream", new StdFn2(15, "__open-input-stream"));
        ns.intern("__open-output-stream", new StdFn2(16, "__open-output-stream"));
        ns.intern("__open-reader", new StdFn2(17, "__open-reader"));
        ns.intern("__open-writer", new StdFn2(18, "__open-writer"));
        Var.pushThreadBindings(Map.of(RT.CURRENT_NS, ns));
        try {
            Compiler.load("""
                (defprotocol Coercions
                  (as-file [x] "Coerce argument to a file.")
                  (as-url [x] "Coerce argument to a URL."))
                (extend-protocol Coercions
                  nil
                  (as-file [_] nil)
                  (as-url [_] nil)
                  Object
                  (as-file [x] (__as-file-default x))
                  (as-url [x] (__as-url-default x)))
                (defprotocol IOFactory
                  (make-reader [x opts] "Creates a BufferedReader.")
                  (make-writer [x opts] "Creates a BufferedWriter.")
                  (make-input-stream [x opts] "Creates a BufferedInputStream.")
                  (make-output-stream [x opts] "Creates a BufferedOutputStream."))
                (def default-streams-impl
                  {:make-reader (fn [x opts] (__open-reader (make-input-stream x opts) opts))
                   :make-writer (fn [x opts] (__open-writer (make-output-stream x opts) opts))
                   :make-input-stream (fn [x opts]
                                        (throw (IllegalArgumentException.
                                                 (str "Cannot open <" (pr-str x) "> as an InputStream."))))
                   :make-output-stream (fn [x opts]
                                         (throw (IllegalArgumentException.
                                                  (str "Cannot open <" (pr-str x) "> as an OutputStream."))))})
                (extend-protocol IOFactory
                  nil
                  (make-reader [x _] (throw (IllegalArgumentException. (str "Cannot open <" (pr-str x) "> as a Reader."))))
                  (make-writer [x _] (throw (IllegalArgumentException. (str "Cannot open <" (pr-str x) "> as a Writer."))))
                  (make-input-stream [x _] (throw (IllegalArgumentException. (str "Cannot open <" (pr-str x) "> as an InputStream."))))
                  (make-output-stream [x _] (throw (IllegalArgumentException. (str "Cannot open <" (pr-str x) "> as an OutputStream."))))
                  Object
                  (make-reader [x opts] (__open-reader x opts))
                  (make-writer [x opts] (__open-writer x opts))
                  (make-input-stream [x opts] (__open-input-stream x opts))
                  (make-output-stream [x opts] (__open-output-stream x opts)))
                (defn input-stream [x & opts]
                  (make-input-stream x (when (seq opts) (apply hash-map opts))))
                (defn output-stream [x & opts]
                  (make-output-stream x (when (seq opts) (apply hash-map opts))))
                (defn reader [x & opts]
                  (make-reader x (when (seq opts) (apply hash-map opts))))
                (defn writer [x & opts]
                  (make-writer x (when (seq opts) (apply hash-map opts))))
                (def ^:private byte-array-type (class (make-array Byte/TYPE 0)))
                (doseq [v [#'as-file #'as-url #'make-reader #'make-writer #'make-input-stream #'make-output-stream]]
                  (alter-meta! v assoc :added "1.2"))
                """, "clojure/java/io.clj");
        } finally {
            Var.popThreadBindings();
        }
        ns.intern("as-relative-path", new StdFn1(24, "as-relative-path"));
        ns.intern("resource", new StdFn12(56, 24, "resource"));
        ns.intern("file", new StdFnV(3, "file"));
        ns.intern("make-parents", new StdFnV(4, "make-parents"));
        ns.intern("copy", new StdFnV(5, "copy"));
        ns.intern("delete-file", new StdFn12(57, 25, "delete-file"));
    }

    private static java.nio.charset.Charset charsetFromOpts(Object opts) {
        if (opts instanceof Map<?, ?> m) {
            Object enc = m.get(Keyword.intern("encoding"));
            if (enc != null) return java.nio.charset.Charset.forName(enc.toString());
        }
        return StandardCharsets.UTF_8;
    }

    private static File asFileImpl(Object x) {
        if (x == null) return null;
        if (x instanceof File f) return f;
        if (x instanceof Path p) return p.toFile();
        if (x instanceof URI u) {
            if (!"file".equals(u.getScheme())) {
                throw new IllegalArgumentException("Not a file: " + u);
            }
            if (u.isOpaque()) {
                return new File(java.net.URLDecoder.decode(u.getSchemeSpecificPart(), StandardCharsets.UTF_8));
            }
            return new File(u);
        }
        if (x instanceof URL url) {
            if (!"file".equals(url.getProtocol())) {
                throw new IllegalArgumentException("Not a file: " + url);
            }
            String p = url.getPath();
            return new File(java.net.URLDecoder.decode(p.replace("+", "%2B"), StandardCharsets.UTF_8));
        }
        if (x instanceof String s) {
            return new File(s);
        }
        throw new IllegalArgumentException("Cannot coerce " + x.getClass().getName() + " to File: " + x);
    }

    private static URL asUrlImpl(Object x) {
        if (x == null) return null;
        try {
            if (x instanceof URL u) return u;
            if (x instanceof URI u) return u.toURL();
            if (x instanceof File f) return f.toURI().toURL();
            if (x instanceof Path p) return p.toUri().toURL();
            return URI.create(x.toString()).toURL();
        } catch (MalformedURLException | IllegalArgumentException e) {
            throw RT.sneakyThrow(e);
        }
    }

    private static boolean hasAppendOpt(Object[] args, int startIdx) {
        Keyword appendKw = Keyword.intern("append");
        for (int i = startIdx; i + 1 < args.length; i += 2) {
            if (appendKw.equals(args[i])) return RT.truthy(args[i + 1]);
        }
        return false;
    }

    private static InputStream openInputStream(Object x) throws IOException {
        if (x instanceof InputStream is) return is instanceof BufferedInputStream ? is : new BufferedInputStream(is);
        if (x instanceof java.net.Socket sock) return new BufferedInputStream(sock.getInputStream());
        if (x instanceof java.nio.channels.ReadableByteChannel ch) return new BufferedInputStream(java.nio.channels.Channels.newInputStream(ch));
        if (x instanceof byte[] bytes) return new BufferedInputStream(new ByteArrayInputStream(bytes));
        if (x instanceof File f) return new BufferedInputStream(new FileInputStream(f));
        if (x instanceof Path p) return new BufferedInputStream(Files.newInputStream(p));
        if (x instanceof URL u) return new BufferedInputStream(u.openStream());
        if (x instanceof URI u) return new BufferedInputStream(u.toURL().openStream());
        if (x instanceof String s) {
            try {
                if (s.contains("://") || s.startsWith("file:") || s.startsWith("jar:")) {
                    return new BufferedInputStream(URI.create(s).toURL().openStream());
                }
            } catch (Exception ignored) {}
            return new BufferedInputStream(new FileInputStream(s));
        }
        throw new IllegalArgumentException("Cannot open <" + x + "> as an InputStream.");
    }

    private static OutputStream openOutputStream(Object x, boolean append) throws IOException {
        if (x instanceof OutputStream os) return os instanceof BufferedOutputStream ? os : new BufferedOutputStream(os);
        if (x instanceof java.net.Socket sock) return new BufferedOutputStream(sock.getOutputStream());
        if (x instanceof java.nio.channels.WritableByteChannel ch) return new BufferedOutputStream(java.nio.channels.Channels.newOutputStream(ch));
        if (x instanceof File f) return new BufferedOutputStream(new FileOutputStream(f, append));
        if (x instanceof Path p) return new BufferedOutputStream(new FileOutputStream(p.toFile(), append));
        if (x instanceof String || x instanceof URI || x instanceof URL) {
            File f = asFileImpl(x);
            return new BufferedOutputStream(new FileOutputStream(f, append));
        }
        throw new IllegalArgumentException("Cannot open <" + x + "> as an OutputStream.");
    }

    private static volatile Namespace testNs;

    private static PrintWriter testOutWriter() {
        Object w = testOutVar.deref();
        if (w instanceof PrintWriter pw) return pw;
        if (w instanceof Writer wr) return new PrintWriter(wr, true);
        return outWriter();
    }

    private static synchronized void initTest() {
        if (LOADED.contains("clojure.test")) return;
        Namespace ns = Namespace.findOrCreate("clojure.test");
        testNs = ns;
        testCountersVar = ns.intern(Symbol.intern("*report-counters*")).bindRoot(new Atom(PersistentHashMap.EMPTY)).setDynamic();
        testVarsVar = ns.intern(Symbol.intern("*testing-vars*")).bindRoot(PersistentList.EMPTY).setDynamic();
        testContextsVar = ns.intern(Symbol.intern("*testing-contexts*")).bindRoot(PersistentList.EMPTY).setDynamic();
        ns.intern(Symbol.intern("*load-tests*")).bindRoot(Boolean.TRUE).setDynamic();
        ns.intern(Symbol.intern("*stack-trace-depth*")).bindRoot(null).setDynamic();
        testOutVar = ns.intern(Symbol.intern("*test-out*")).bindRoot(RT.OUT.deref()).setDynamic();

        ns.intern("inc-report-counter", new StdFn1(25, "inc-report-counter"));
        ns.intern("testing-vars-str", new StdFn1(26, "testing-vars-str"));
        ns.intern("testing-contexts-str", new StdFn0(0, "testing-contexts-str"));
        ns.intern("file-position", new StdFn1(27, "file-position"));
        ns.intern("function?", new StdFn1(28, "function?"));
        ns.intern("successful?", new StdFn1(29, "successful?"));
        ns.internMacro("with-test-out", new StdFnV(6, "with-test-out"));

        MultiFn reportMulti = new MultiFn("report", new StdFn1(30, "report-dispatch"), Keyword.intern("default"));
        Fn noopReport = new StdFn1(31, "report-noop");
        reportMulti.addMethod(Keyword.intern("default"), noopReport);
        reportMulti.addMethod(K_BEGIN_TEST_NS, new StdFn1(32, "report-begin-test-ns"));
        reportMulti.addMethod(K_END_TEST_NS, noopReport);
        reportMulti.addMethod(K_BEGIN_TEST_VAR, noopReport);
        reportMulti.addMethod(K_END_TEST_VAR, noopReport);
        reportMulti.addMethod(K_SUMMARY, new StdFn1(33, "report-summary"));
        reportMulti.addMethod(K_PASS, new StdFn1(34, "report-pass"));
        reportMulti.addMethod(K_FAIL, new StdFn1(35, "report-fail"));
        reportMulti.addMethod(K_ERROR, new StdFn1(36, "report-error"));
        testReportVar = ns.intern("report", reportMulti).setDynamic();

        ns.intern("do-report", new StdFn1(37, "do-report"));
        ns.internMacro("deftest", new StdFnV(7, "deftest"));
        ns.internMacro("deftest-", new StdFnV(8, "deftest-"));
        ns.internMacro("set-test", new StdFnV(9, "set-test"));
        ns.internMacro("with-test", new StdFnV(10, "with-test"));
        ns.internMacro("testing", new StdFnV(11, "testing"));

        composeFixturesFn = new StdFn2(19, "compose-fixtures");
        ns.intern("compose-fixtures", composeFixturesFn);

        joinFixturesFn = new StdFn1(38, "join-fixtures");
        ns.intern("join-fixtures", joinFixturesFn);

        ns.intern("use-fixtures", new StdFnV(12, "use-fixtures"));
        ns.intern("stacktrace-file-and-line", new StdFn1(39, "stacktrace-file-and-line"));
        ns.intern("file-and-line", new StdFn2(20, "file-and-line"));

        LOADED.add("clojure.test");
        Var.pushThreadBindings(Map.of(RT.CURRENT_NS, ns));
        try {
            Compiler.load("""
                (clojure.core/refer-clojure)

                (defn function? [x]
                  (if (symbol? x)
                    (when-let [v (resolve x)]
                      (and (var? v)
                           (not (:macro (meta v)))
                           (fn? @v)))
                    (fn? x)))

                (defn __report-any [value msg form]
                  (if value
                    (do-report {:type :pass, :message msg, :expected form, :actual value})
                    (do-report {:type :fail, :message msg, :expected form, :actual value}))
                  value)

                (defn __report-pred [pred values msg form pred-sym]
                  (let [result (apply pred values)]
                    (if result
                      (do-report {:type :pass, :message msg, :expected form, :actual (cons pred values)})
                      (do-report {:type :fail, :message msg, :expected form, :actual (list 'not (cons pred-sym values))}))
                    result))

                (defn __report-err [msg form t]
                  (do-report {:type :error, :message msg, :expected form, :actual t}))

                (defn assert-any [msg form]
                  `(__report-any ~form ~msg '~form))

                (defn assert-predicate [msg form]
                  (let [args (rest form)
                        pred (first form)]
                    `(__report-pred ~pred (list ~@args) ~msg '~form '~pred)))

                (defmulti assert-expr (fn [msg form]
                                        (cond
                                          (nil? form) :always-fail
                                          (seq? form) (first form)
                                          :else :default)))

                (defmethod assert-expr :always-fail [msg form]
                  `(do-report {:type :fail, :message ~msg}))

                (defmethod assert-expr :default [msg form]
                  (if (and (sequential? form) (function? (first form)))
                    (assert-predicate msg form)
                    (assert-any msg form)))

                (defmethod assert-expr 'instance? [msg form]
                  `(let [klass# ~(nth form 1)
                         object# ~(nth form 2)
                         result# (instance? klass# object#)]
                     (if result#
                       (do-report {:type :pass, :message ~msg,
                                   :expected '~form, :actual (class object#)})
                       (do-report {:type :fail, :message ~msg,
                                   :expected '~form, :actual (class object#)}))
                     result#))

                (defmethod assert-expr 'thrown? [msg form]
                  (let [klass (second form)
                        body (nthnext form 2)]
                    `(try ~@body
                          (do-report {:type :fail, :message ~msg,
                                      :expected '~form, :actual nil})
                          (catch ~klass e#
                            (do-report {:type :pass, :message ~msg,
                                        :expected '~form, :actual e#})
                            e#))))

                (defmethod assert-expr 'thrown-with-msg? [msg form]
                  (let [klass (nth form 1)
                        re (nth form 2)
                        body (nthnext form 3)]
                    `(try ~@body
                          (do-report {:type :fail, :message ~msg, :expected '~form, :actual nil})
                          (catch ~klass e#
                            (let [m# (.getMessage e#)]
                              (if (and m# (re-find ~re m#))
                                (do-report {:type :pass, :message ~msg,
                                            :expected '~form, :actual e#})
                                (do-report {:type :fail, :message ~msg,
                                            :expected '~form, :actual e#})))
                            e#))))

                (defmethod assert-expr 'do [msg form]
                  `(do ~@(map (fn [f] `(is ~f ~msg)) (rest form))))

                (defmacro try-expr [msg form]
                  `(try ~(assert-expr msg form)
                        (catch Throwable t#
                          (__report-err ~msg '~form t#))))

                (defmacro is
                  ([form] `(is ~form nil))
                  ([form msg] `(try-expr ~msg ~form)))
                """, "clojure/test.clj");
        } finally {
            Var.popThreadBindings();
        }

        ns.internMacro("are", new StdFnV(13, "are"));

        testVarFn = new StdFn1(41, "test-var");
        ns.intern("test-var", testVarFn);

        testVarsFn = new StdFn1(42, "test-vars");
        ns.intern("test-vars", testVarsFn);

        testAllVarsFn = new StdFn1(43, "test-all-vars");
        ns.intern("test-all-vars", testAllVarsFn);

        testNsFn = new StdFn1(44, "test-ns");
        ns.intern("test-ns", testNsFn);

        ns.intern("run-test-var", new StdFn1(45, "run-test-var"));
        ns.intern("__run-test-sym", new StdFn2(21, "__run-test-sym"));
        ns.internMacro("run-test", new StdFn1(46, "run-test"));
        ns.intern("run-tests", new StdFnV(14, "run-tests"));
        ns.intern("run-all-tests", new StdFn01(1, 53, "run-all-tests"));

        LOADED.add("clojure.test");
    }

    private static synchronized void initRepl() {
        if (LOADED.contains("clojure.repl")) return;
        Namespace ns = Namespace.findOrCreate("clojure.repl");
        Var docVar = RT.CLOJURE_NS.findInternedVar(Symbol.intern("doc"));
        if (docVar != null) ns.refer(Symbol.intern("doc"), docVar);
        Var printDocVar = RT.CLOJURE_NS.findInternedVar(Symbol.intern("print-doc"));
        if (printDocVar != null) ns.refer(Symbol.intern("print-doc"), printDocVar);

        ns.intern("apropos", new StdFn1(47, "apropos"));
        ns.intern("dir-fn", new StdFn1(48, "dir-fn"));
        ns.internMacro("dir", new StdFn1(49, "dir"));
        ns.intern("find-doc", new StdFn1(50, "find-doc"));

        ns.intern("pst", new Fn.NamedFn("pst") {
            @Override public Object invoke() { return pstImpl(RT.STAR_E.deref(), 12); }
            @Override public Object invoke(Object eOrDepth) {
                if (eOrDepth instanceof Number n) return pstImpl(RT.STAR_E.deref(), n.intValue());
                return pstImpl(eOrDepth, 12);
            }
            @Override public Object invoke(Object e, Object depth) { return pstImpl(e, toInt(depth)); }
        });

        ns.intern("source-fn", new StdFn1(51, "source-fn"));
        ns.internMacro("source", new StdFn1(52, "source"));

        LOADED.add("clojure.repl");
    }

    private static Var resolveVarForRepl(Object sym) {
        if (sym instanceof Var v) return v;
        if (sym instanceof Symbol s) {
            Namespace cur = RT.currentNS();
            if (s.ns != null) {
                Namespace target = cur.lookupAlias(Symbol.intern(s.ns));
                if (target == null) target = Namespace.find(Symbol.intern(s.ns));
                return target != null ? target.findInternedVar(Symbol.intern(s.name)) : null;
            }
            Object mapped = cur.getMappings().get(s);
            if (mapped instanceof Var v) return v;
            return RT.CLOJURE_NS.findInternedVar(s);
        }
        return null;
    }

    static PrintWriter outWriter() {
        return toPrintWriter(RT.OUT.get());
    }

    static PrintWriter errWriter() {
        return toPrintWriter(RT.ERR.get());
    }

    static PrintWriter toPrintWriter(Object w) {
        if (w instanceof PrintWriter pw) return pw;
        if (w instanceof Writer wr) return new PrintWriter(wr, true);
        return new PrintWriter(System.out, true);
    }

    static int toInt(Object o) {
        return (int) Numbers.toLong(o);
    }

    private static Object pstImpl(Object tObj, int depth) {
        if (!(tObj instanceof Throwable t)) return null;
        PrintWriter err = errWriter();
        err.println(t.getClass().getName() + (t.getMessage() != null ? ": " + t.getMessage() : ""));
        StackTraceElement[] st = t.getStackTrace();
        int lim = Math.min(depth, st.length);
        for (int i = 0; i < lim; i++) {
            err.println("\t" + st[i]);
        }
        if (t.getCause() != null) {
            err.println("Caused by:");
            pstImpl(t.getCause(), depth);
        }
        err.flush();
        return null;
    }

    private static Object substituteAreTemplate(Object form, Map<Symbol, Object> subs) {
        if (form instanceof Symbol s) {
            Symbol key = s.withMeta(null);
            if (subs.containsKey(key)) return subs.get(key);
            return form;
        }
        if (form instanceof ISeq seq) {
            List<Object> items = new ArrayList<>();
            for (ISeq s = seq.seq(); s != null; s = s.next()) {
                items.add(substituteAreTemplate(s.first(), subs));
            }
            Object res = PersistentList.create(items);
            if (form instanceof IMeta im && im.meta() != null && res instanceof IObj io) {
                return io.withMeta(im.meta());
            }
            return res;
        }
        if (form instanceof PersistentVector pv) {
            List<Object> items = new ArrayList<>(pv.count());
            for (int i = 0; i < pv.count(); i++) {
                items.add(substituteAreTemplate(pv.nth(i), subs));
            }
            PersistentVector res = PersistentVector.create(items);
            return pv.meta() != null ? res.withMeta(pv.meta()) : res;
        }
        if (form instanceof IPersistentMap pm) {
            PersistentHashMap.TransientHashMap tm = PersistentHashMap.EMPTY.asTransient();
            for (ISeq s = pm.seq(); s != null; s = s.next()) {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
                tm = tm.assoc(substituteAreTemplate(e.getKey(), subs), substituteAreTemplate(e.getValue(), subs));
            }
            PersistentHashMap res = tm.persistent();
            PersistentHashMap m = (pm instanceof IMeta im) ? im.meta() : null;
            return m != null ? res.withMeta(m) : res;
        }
        if (form instanceof PersistentHashSet ps) {
            PersistentHashSet.TransientHashSet ts = PersistentHashSet.EMPTY.asTransient();
            for (ISeq s = ps.seq(); s != null; s = s.next()) {
                ts = ts.conj(substituteAreTemplate(s.first(), subs));
            }
            PersistentHashSet res = ts.persistent();
            return ps.meta() != null ? res.withMeta(ps.meta()) : res;
        }
        return form;
    }

    private static Object call0(int id) {
        return switch (id) {
            case 0 -> {
                List<String> parts = new ArrayList<>();
                for (ISeq s = RT.seq(testContextsVar.deref()); s != null; s = s.next()) {
                    parts.add(String.valueOf(s.first()));
                }
                Collections.reverse(parts);
                yield String.join(" ", parts);
            }
            case 1 -> {
                List<Object> all = new ArrayList<>(Namespace.all());
                yield ((Fn) testNs.findInternedVar(Symbol.intern("run-tests")).deref()).applyTo(all.toArray());
            }
            default -> throw new IllegalStateException("Unknown StdFn0 id: " + id);
        };
    }

    private static Object call1(int id, Object a) {
        return switch (id) {
            case 0 -> a == null || a.toString().isBlank();
            case 1 -> {
                String str = a.toString();
                if (str.isEmpty()) yield str;
                yield Character.toUpperCase(str.charAt(0)) + str.substring(1).toLowerCase(Locale.ROOT);
            }
            case 2 -> a.toString().toLowerCase(Locale.ROOT);
            case 3 -> a.toString().toUpperCase(Locale.ROOT);
            case 4 -> new StringBuilder(a.toString()).reverse().toString();
            case 5 -> a.toString().strip();
            case 6 -> a.toString().stripLeading();
            case 7 -> a.toString().stripTrailing();
            case 8 -> {
                String str = a.toString();
                int end = str.length();
                while (end > 0 && (str.charAt(end - 1) == '\n' || str.charAt(end - 1) == '\r')) end--;
                yield str.substring(0, end);
            }
            case 9 -> PersistentVector.createOwning((Object[]) a.toString().split("\\r?\\n"));
            case 10 -> Matcher.quoteReplacement(a.toString());
            case 11 -> {
                PersistentHashMap.TransientHashMap t = PersistentHashMap.EMPTY.asTransient();
                for (ISeq s = RT.seq(a); s != null; s = s.next()) {
                    Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
                    t = t.assoc(e.getValue(), e.getKey());
                }
                yield t.persistent();
            }
            case 12 -> postwalkImpl(KW_KEYS_FN, a);
            case 13 -> {
                if (a instanceof IPersistentMap pm) {
                    PersistentHashMap.TransientHashMap t = PersistentHashMap.EMPTY.asTransient();
                    for (ISeq s = pm.seq(); s != null; s = s.next()) {
                        Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
                        Object k = e.getKey() instanceof String str ? Keyword.intern(str) : e.getKey();
                        t = t.assoc(k, e.getValue());
                    }
                    yield t.persistent();
                }
                yield a;
            }
            case 14 -> postwalkImpl(STR_KEYS_FN, a);
            case 15 -> {
                if (a instanceof IPersistentMap pm) {
                    PersistentHashMap.TransientHashMap t = PersistentHashMap.EMPTY.asTransient();
                    for (ISeq s = pm.seq(); s != null; s = s.next()) {
                        Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
                        Object k = e.getKey() instanceof Keyword kw ? kw.getName() : e.getKey();
                        t = t.assoc(k, e.getValue());
                    }
                    yield t.persistent();
                }
                yield a;
            }
            case 16 -> postwalkImpl(POSTWALK_DEMO_FN, a);
            case 17 -> {
                System.out.println("Walked: " + RT.printString(a));
                yield a;
            }
            case 18 -> prewalkImpl(PREWALK_DEMO_FN, a);
            case 19 -> {
                System.out.println("Walked: " + RT.printString(a));
                yield a;
            }
            case 20 -> {
                Var mx = RT.CLOJURE_NS.findInternedVar(Symbol.intern("macroexpand"));
                Fn mxFn = mx != null ? (Fn) mx.deref() : null;
                yield prewalkImpl(new MacroexpandAllFn(mxFn), a);
            }
            case 21 -> a;
            case 22 -> asFileImpl(a);
            case 23 -> asUrlImpl(a);
            case 24 -> {
                File f = (File) javaIoNs.findInternedVar(Symbol.intern("as-file")).invoke(a);
                if (f == null) throw new IllegalArgumentException("Cannot coerce to File: null");
                if (f.isAbsolute()) throw new IllegalArgumentException(f + " is not a relative path");
                yield f.getPath();
            }
            case 25 -> {
                Object aObj = testCountersVar.deref();
                if (aObj instanceof Atom at) {
                    at.swap(new IncCounterFn(a));
                }
                yield null;
            }
            case 26 -> {
                StringBuilder sb = new StringBuilder();
                for (ISeq s = RT.seq(testVarsVar.deref()); s != null; s = s.next()) {
                    if (!sb.isEmpty()) sb.append(' ');
                    Object v = s.first();
                    sb.append(v instanceof Var vr ? vr.sym.name : String.valueOf(v));
                }
                yield sb.toString();
            }
            case 27 -> {
                int n = toInt(a);
                StackTraceElement[] st = new Throwable().getStackTrace();
                if (n >= 0 && n < st.length) {
                    StackTraceElement ste = st[n];
                    yield PersistentVector.createOwning(ste.getFileName(), (long) ste.getLineNumber());
                }
                yield PersistentVector.createOwning(null, -1L);
            }
            case 28 -> a instanceof Fn;
            case 29 -> {
                if (!(a instanceof Map<?, ?>)) yield Boolean.FALSE;
                long fails = Numbers.toLong(RT.get(a, K_FAIL, 0L));
                long errs = Numbers.toLong(RT.get(a, K_ERROR, 0L));
                yield fails == 0L && errs == 0L;
            }
            case 30 -> RT.get(a, K_TYPE);
            case 31 -> null;
            case 32 -> {
                PrintWriter pw = testOutWriter();
                Object tns = RT.get(a, K_NS);
                pw.println("\nTesting " + (tns instanceof Namespace tn ? tn.name : tns));
                pw.flush();
                yield null;
            }
            case 33 -> {
                PrintWriter pw = testOutWriter();
                long totalTest = Numbers.toLong(RT.get(a, K_TEST, 0L));
                long totalPass = Numbers.toLong(RT.get(a, K_PASS, 0L));
                long totalFail = Numbers.toLong(RT.get(a, K_FAIL, 0L));
                long totalErr = Numbers.toLong(RT.get(a, K_ERROR, 0L));
                pw.println("Ran " + totalTest + " tests containing " + (totalPass + totalFail + totalErr) + " assertions.");
                pw.println(totalFail + " failures, " + totalErr + " errors.");
                pw.flush();
                yield null;
            }
            case 34 -> {
                ((Fn) testNs.findInternedVar(Symbol.intern("inc-report-counter")).deref()).invoke(K_PASS);
                yield null;
            }
            case 35 -> {
                ((Fn) testNs.findInternedVar(Symbol.intern("inc-report-counter")).deref()).invoke(K_FAIL);
                String ctx = String.valueOf(((Fn) testNs.findInternedVar(Symbol.intern("testing-contexts-str")).deref()).invoke());
                String vars = String.valueOf(((Fn) testNs.findInternedVar(Symbol.intern("testing-vars-str")).deref()).invoke(a));
                PrintWriter pw = testOutWriter();
                pw.println("FAIL in (" + vars + ")" + (ctx.isEmpty() ? "" : " " + ctx)
                        + ": " + RT.get(a, K_MESSAGE, "")
                        + " expected: " + RT.printString(RT.get(a, K_EXPECTED))
                        + " actual: " + RT.printString(RT.get(a, K_ACTUAL)));
                pw.flush();
                yield null;
            }
            case 36 -> {
                ((Fn) testNs.findInternedVar(Symbol.intern("inc-report-counter")).deref()).invoke(K_ERROR);
                String ctx = String.valueOf(((Fn) testNs.findInternedVar(Symbol.intern("testing-contexts-str")).deref()).invoke());
                String vars = String.valueOf(((Fn) testNs.findInternedVar(Symbol.intern("testing-vars-str")).deref()).invoke(a));
                PrintWriter pw = testOutWriter();
                pw.println("ERROR in (" + vars + ")" + (ctx.isEmpty() ? "" : " " + ctx)
                        + ": " + RT.get(a, K_MESSAGE, "")
                        + " expected: " + RT.printString(RT.get(a, K_EXPECTED))
                        + " actual: " + RT.printString(RT.get(a, K_ACTUAL)));
                pw.flush();
                yield null;
            }
            case 37 -> ((Fn) testReportVar.deref()).invoke(a);
            case 38 -> {
                Fn combined = DEFAULT_FIXTURE_FN;
                List<Fn> list = new ArrayList<>();
                for (ISeq s = RT.seq(a); s != null; s = s.next()) {
                    list.add((Fn) s.first());
                }
                for (int i = list.size() - 1; i >= 0; i--) {
                    combined = (Fn) composeFixturesFn.invoke(list.get(i), combined);
                }
                yield combined;
            }
            case 39 -> {
                StackTraceElement[] st = (a instanceof StackTraceElement[] arr) ? arr : new StackTraceElement[0];
                if (st.length > 0 && st[0] != null) {
                    StackTraceElement s = st[0];
                    yield PersistentHashMap.create(K_FILE, s.getFileName(), K_LINE, (long) s.getLineNumber());
                }
                yield PersistentHashMap.create(K_FILE, null, K_LINE, null);
            }
            case 40 -> ((Fn) a).invoke();
            case 41 -> {
                Var v = (Var) a;
                Object tMeta = v.meta().valAt(K_TEST);
                if (!RT.truthy(tMeta)) yield null;
                ((Fn) testNs.findInternedVar(Symbol.intern("inc-report-counter")).deref()).invoke(K_TEST);
                Var.pushThreadBindings(Map.of(testVarsVar, RT.conj(testVarsVar.deref(), v)));
                try {
                    ((Fn) testReportVar.deref()).invoke(PersistentHashMap.create(
                            K_TYPE, K_BEGIN_TEST_VAR, K_VAR, v));
                    try {
                        if (tMeta instanceof Fn tf) tf.invoke();
                        else v.invoke();
                    } catch (Throwable t) {
                        ((Fn) testReportVar.deref()).invoke(PersistentHashMap.create(
                                K_TYPE, K_ERROR,
                                K_MESSAGE, "Uncaught exception, not in assertion.",
                                K_EXPECTED, null,
                                K_ACTUAL, t));
                    } finally {
                        ((Fn) testReportVar.deref()).invoke(PersistentHashMap.create(
                                K_TYPE, K_END_TEST_VAR, K_VAR, v));
                    }
                } finally {
                    Var.popThreadBindings();
                }
                yield null;
            }
            case 42 -> {
                Map<Namespace, List<Var>> byNs = new LinkedHashMap<>();
                for (ISeq s = RT.seq(a); s != null; s = s.next()) {
                    if (s.first() instanceof Var v) {
                        List<Var> list = byNs.get(v.ns);
                        if (list == null) {
                            list = new ArrayList<>();
                            byNs.put(v.ns, list);
                        }
                        list.add(v);
                    }
                }
                for (Map.Entry<Namespace, List<Var>> entry : byNs.entrySet()) {
                    Namespace targetNs = entry.getKey();
                    PersistentHashMap nsMeta = targetNs.meta();
                    Fn onceFixture = (Fn) joinFixturesFn.invoke(nsMeta != null ? nsMeta.valAt(K_ONCE_FIXTURES) : null);
                    Fn eachFixture = (Fn) joinFixturesFn.invoke(nsMeta != null ? nsMeta.valAt(K_EACH_FIXTURES) : null);
                    onceFixture.invoke(new RunNsVarsFn(eachFixture, entry.getValue()));
                }
                yield null;
            }
            case 43 -> {
                Namespace targetNs = a instanceof Namespace n ? n : Namespace.find((Symbol) a);
                if (targetNs == null) yield null;
                List<Var> vars = new ArrayList<>();
                for (Map.Entry<Symbol, Object> e : targetNs.getMappings().entrySet()) {
                    if (e.getValue() instanceof Var v && v.ns == targetNs && RT.truthy(v.meta().valAt(K_TEST))) {
                        vars.add(v);
                    }
                }
                yield testVarsFn.invoke(PersistentList.create(vars));
            }
            case 44 -> {
                Namespace targetNs = a instanceof Namespace n ? n : Namespace.find((Symbol) a);
                if (targetNs == null) throw new IllegalArgumentException("No namespace: " + a);
                Atom report = new Atom(PersistentHashMap.create(
                        K_TEST, 0L, K_PASS, 0L, K_FAIL, 0L, K_ERROR, 0L));
                Var.pushThreadBindings(Map.of(testCountersVar, report));
                try {
                    ((Fn) testReportVar.deref()).invoke(PersistentHashMap.create(
                            K_TYPE, K_BEGIN_TEST_NS, K_NS, targetNs));
                    Var hook = targetNs.findInternedVar(Symbol.intern("test-ns-hook"));
                    if (hook != null && hook.isBound() && hook.deref() instanceof Fn hookFn) {
                        hookFn.invoke();
                    } else {
                        testAllVarsFn.invoke(targetNs);
                    }
                    ((Fn) testReportVar.deref()).invoke(PersistentHashMap.create(
                            K_TYPE, K_END_TEST_NS, K_NS, targetNs));
                    yield report.deref();
                } finally {
                    Var.popThreadBindings();
                }
            }
            case 45 -> {
                Var v = (Var) a;
                if (v == null || v.meta() == null || v.meta().valAt(K_TEST) == null) {
                    PrintWriter err = errWriter();
                    err.println(v + " is not a test");
                    err.flush();
                    yield null;
                }
                Atom report = new Atom(PersistentHashMap.create(
                        K_TEST, 0L, K_PASS, 0L, K_FAIL, 0L, K_ERROR, 0L));
                Var.pushThreadBindings(Map.of(testCountersVar, report));
                try {
                    ((Fn) testReportVar.deref()).invoke(PersistentHashMap.create(
                            K_TYPE, K_BEGIN_TEST_NS, K_NS, v.ns));
                    testVarsFn.invoke(PersistentList.createFromArray(v));
                    ((Fn) testReportVar.deref()).invoke(PersistentHashMap.create(
                            K_TYPE, K_END_TEST_NS, K_NS, v.ns));
                    IPersistentMap m = (IPersistentMap) report.deref();
                    PersistentHashMap summary = PersistentHashMap.create(
                            K_TEST, Numbers.toLong(m.valAt(K_TEST, 0L)),
                            K_PASS, Numbers.toLong(m.valAt(K_PASS, 0L)),
                            K_FAIL, Numbers.toLong(m.valAt(K_FAIL, 0L)),
                            K_ERROR, Numbers.toLong(m.valAt(K_ERROR, 0L)),
                            K_TYPE, K_SUMMARY);
                    ((Fn) testReportVar.deref()).invoke(summary);
                    yield summary;
                } finally {
                    Var.popThreadBindings();
                }
            }
            case 46 -> PersistentList.createFromArray(
                    Symbol.intern("clojure.test", "__run-test-sym"),
                    PersistentList.createFromArray(Symbol.intern("quote"), RT.currentNS().name),
                    PersistentList.createFromArray(Symbol.intern("quote"), a));
            case 47 -> {
                Pattern p = a instanceof Pattern pat ? pat : Pattern.compile(Pattern.quote(a.toString()));
                boolean strMatch = !(a instanceof Pattern);
                List<Symbol> found = new ArrayList<>();
                for (Namespace n : Namespace.all()) {
                    for (Map.Entry<Symbol, Object> e : n.getMappings().entrySet()) {
                        if (e.getValue() instanceof Var v && v.ns == n) {
                            String symName = e.getKey().name;
                            boolean matches = strMatch ? symName.contains(a.toString()) : p.matcher(symName).find();
                            if (matches) found.add(Symbol.intern(n.name.name, symName));
                        }
                    }
                }
                found.sort(new Comparator<Symbol>() {
                    @Override public int compare(Symbol s1, Symbol s2) {
                        int c = s1.ns.compareTo(s2.ns);
                        return c != 0 ? c : s1.name.compareTo(s2.name);
                    }
                });
                yield PersistentList.create(found);
            }
            case 48 -> {
                Namespace target = a instanceof Namespace n ? n : null;
                if (target == null && a instanceof Symbol s) {
                    target = RT.currentNS().lookupAlias(s);
                    if (target == null) target = Namespace.find(s);
                }
                if (target == null) throw new RuntimeException("No namespace: " + a + " found");
                List<Symbol> syms = new ArrayList<>();
                for (Map.Entry<Symbol, Object> e : target.getMappings().entrySet()) {
                    if (e.getValue() instanceof Var v && v.ns == target) {
                        syms.add(e.getKey());
                    }
                }
                syms.sort(new Comparator<Symbol>() {
                    @Override public int compare(Symbol s1, Symbol s2) {
                        return s1.name.compareTo(s2.name);
                    }
                });
                yield PersistentList.create(syms);
            }
            case 49 -> PersistentList.createFromArray(
                    Symbol.intern("doseq"),
                    PersistentVector.createOwning(
                            Symbol.intern("v__"),
                            PersistentList.createFromArray(Symbol.intern("clojure.repl", "dir-fn"),
                                    PersistentList.createFromArray(Symbol.intern("quote"), a))),
                    PersistentList.createFromArray(Symbol.intern("println"), Symbol.intern("v__")));
            case 50 -> {
                Pattern p = a instanceof Pattern pat ? pat : Pattern.compile(a.toString(), Pattern.CASE_INSENSITIVE);
                PrintWriter out = outWriter();
                Var printDocVar = RT.CLOJURE_NS.findInternedVar(Symbol.intern("print-doc"));
                for (Namespace n : Namespace.all()) {
                    List<Var> matched = new ArrayList<>();
                    for (Map.Entry<Symbol, Object> e : n.getMappings().entrySet()) {
                        if (e.getValue() instanceof Var v && v.ns == n) {
                            String name = v.sym.name;
                            Object d = v.meta().valAt(K_DOC);
                            String doc = d == null ? "" : d.toString();
                            if (p.matcher(name).find() || (!doc.isEmpty() && p.matcher(doc).find())) {
                                matched.add(v);
                            }
                        }
                    }
                    matched.sort(new Comparator<Var>() {
                        @Override public int compare(Var v1, Var v2) {
                            return v1.sym.name.compareTo(v2.sym.name);
                        }
                    });
                    for (Var v : matched) {
                        if (printDocVar != null && printDocVar.deref() instanceof Fn pd) {
                            pd.invoke(v);
                        } else {
                            out.println("-------------------------");
                            out.println(v.ns.name.name + "/" + v.sym.name);
                            Object d = v.meta().valAt(K_DOC);
                            if (d != null) out.println("  " + d);
                        }
                    }
                }
                out.flush();
                yield null;
            }
            case 51 -> {
                Object re = RT.READ_EVAL.deref();
                if (!(re instanceof Boolean)) {
                    throw new IllegalStateException("Var clojure.core/*read-eval* is " + re + ", reading disabled");
                }
                Var v = resolveVarForRepl(a);
                if (v == null) yield null;
                Object fileObj = v.meta().valAt(K_FILE);
                Object lineObj = v.meta().valAt(K_LINE);
                if (fileObj == null || lineObj == null) yield null;
                int line = toInt(lineObj);
                if (line <= 0) yield null;
                String file = fileObj.toString();
                try (InputStream is = Files.exists(Path.of(file)) ? Files.newInputStream(Path.of(file))
                        : RT.baseLoader().getResourceAsStream(file)) {
                    if (is == null) yield null;
                    List<String> lines = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8)).lines().toList();
                    if (line > lines.size()) yield null;
                    StringBuilder sb = new StringBuilder();
                    int depth = 0;
                    boolean started = false;
                    for (int i = line - 1; i < lines.size(); i++) {
                        String l = lines.get(i);
                        if (i > line - 1) sb.append('\n');
                        sb.append(l);
                        boolean inStr = false;
                        for (int j = 0; j < l.length(); j++) {
                            char c = l.charAt(j);
                            if (c == '"' && (j == 0 || l.charAt(j - 1) != '\\')) inStr = !inStr;
                            if (inStr) continue;
                            if (c == ';') break;
                            if (c == '(' || c == '[' || c == '{') { depth++; started = true; }
                            else if (c == ')' || c == ']' || c == '}') depth--;
                        }
                        if (started && depth <= 0) break;
                    }
                    yield sb.toString();
                } catch (IOException e) {
                    yield null;
                }
            }
            case 52 -> PersistentList.createFromArray(
                    Symbol.intern("println"),
                    PersistentList.createFromArray(
                            Symbol.intern("or"),
                            PersistentList.createFromArray(Symbol.intern("clojure.repl", "source-fn"),
                                    PersistentList.createFromArray(Symbol.intern("quote"), a)),
                            "Source not found"));
            case 53 -> {
                Pattern pat = a instanceof Pattern p ? p : Pattern.compile(String.valueOf(a));
                List<Object> matched = new ArrayList<>();
                for (Namespace n : Namespace.all()) {
                    if (pat.matcher(n.name.name).find()) matched.add(n);
                }
                yield ((Fn) testNs.findInternedVar(Symbol.intern("run-tests")).deref()).applyTo(matched.toArray());
            }
            case 54 -> joinStrings("", a);
            case 55 -> Reader.readEdnString(null, (String) a);
            case 56 -> RT.baseLoader().getResource(a.toString());
            case 57 -> {
                File file = asFileImpl(a);
                if (file != null && !file.delete()) {
                    throw RT.sneakyThrow(new IOException("Couldn't delete " + file));
                }
                yield Boolean.TRUE;
            }
            default -> throw new IllegalStateException("Unknown StdFn1 id: " + id);
        };
    }

    private static Object call2(int id, Object a, Object b) {
        return switch (id) {
            case 0 -> a.toString().endsWith(b.toString());
            case 1 -> a.toString().startsWith(b.toString());
            case 2 -> a.toString().contains(b.toString());
            case 3 -> {
                String str = a.toString();
                StringBuilder sb = new StringBuilder(str.length());
                Fn fn = b instanceof Fn f ? f : null;
                for (int i = 0; i < str.length(); i++) {
                    char c = str.charAt(i);
                    Object rep = fn != null ? fn.invoke(c) : RT.get(b, c);
                    if (rep != null) sb.append(rep);
                    else sb.append(c);
                }
                yield sb.toString();
            }
            case 4 -> {
                Fn p = (Fn) a;
                PersistentHashSet.TransientHashSet t = PersistentHashSet.EMPTY.asTransient();
                for (ISeq s = RT.seq(b); s != null; s = s.next()) {
                    Object elem = s.first();
                    if (RT.truthy(p.invoke(elem))) t = t.conj(elem);
                }
                PersistentHashSet res = t.persistent();
                if (b instanceof IMeta im && im.meta() != null) res = res.withMeta(im.meta());
                yield res;
            }
            case 5 -> {
                if (a == null) yield Boolean.TRUE;
                if (b == null) yield RT.count(a) == 0 ? Boolean.TRUE : Boolean.FALSE;
                if (RT.count(a) > RT.count(b)) yield Boolean.FALSE;
                for (ISeq s = RT.seq(a); s != null; s = s.next()) {
                    boolean has = (b instanceof Set<?> set) ? set.contains(s.first()) : RT.contains(b, s.first());
                    if (!has) yield Boolean.FALSE;
                }
                yield Boolean.TRUE;
            }
            case 6 -> {
                if (b == null) yield Boolean.TRUE;
                if (a == null) yield RT.count(b) == 0 ? Boolean.TRUE : Boolean.FALSE;
                if (RT.count(a) < RT.count(b)) yield Boolean.FALSE;
                for (ISeq s = RT.seq(b); s != null; s = s.next()) {
                    boolean has = (a instanceof Set<?> set) ? set.contains(s.first()) : RT.contains(a, s.first());
                    if (!has) yield Boolean.FALSE;
                }
                yield Boolean.TRUE;
            }
            case 7 -> renameKeysImpl(a, b);
            case 8 -> {
                Set<Object> keySet = toKeySet(b);
                PersistentHashSet.TransientHashSet t = PersistentHashSet.EMPTY.asTransient();
                for (ISeq s = RT.seq(a); s != null; s = s.next()) {
                    t = t.conj(selectKeysSet(s.first(), keySet));
                }
                PersistentHashSet res = t.persistent();
                if (a instanceof IMeta im && im.meta() != null) res = res.withMeta(im.meta());
                yield res;
            }
            case 9 -> {
                PersistentHashSet.TransientHashSet t = PersistentHashSet.EMPTY.asTransient();
                for (ISeq s = RT.seq(a); s != null; s = s.next()) {
                    t = t.conj(renameKeysImpl(s.first(), b));
                }
                PersistentHashSet res = t.persistent();
                if (a instanceof IMeta im && im.meta() != null) res = res.withMeta(im.meta());
                yield res;
            }
            case 10 -> {
                Set<Object> keySet = toKeySet(b);
                Map<Object, PersistentHashSet.TransientHashSet> groups = new LinkedHashMap<>();
                for (ISeq s = RT.seq(a); s != null; s = s.next()) {
                    Object row = s.first();
                    Object ik = selectKeysSet(row, keySet);
                    PersistentHashSet.TransientHashSet g = groups.get(ik);
                    if (g == null) {
                        g = PersistentHashSet.EMPTY.asTransient();
                        groups.put(ik, g);
                    }
                    g.conj(row);
                }
                PersistentHashMap.TransientHashMap ret = PersistentHashMap.EMPTY.asTransient();
                for (Map.Entry<Object, PersistentHashSet.TransientHashSet> e : groups.entrySet()) {
                    ret = ret.assoc(e.getKey(), e.getValue().persistent());
                }
                yield ret.persistent();
            }
            case 11 -> postwalkImpl((Fn) a, b);
            case 12 -> prewalkImpl((Fn) a, b);
            case 13 -> postwalkImpl(new ReplaceInnerFn("postwalk-replace-fn", a), b);
            case 14 -> prewalkImpl(new ReplaceInnerFn("prewalk-replace-fn", a), b);
            case 15 -> {
                try {
                    yield openInputStream(a);
                } catch (IOException e) {
                    throw RT.sneakyThrow(e);
                }
            }
            case 16 -> {
                try {
                    boolean append = b instanceof Map<?, ?> m && RT.truthy(m.get(K_APPEND));
                    yield openOutputStream(a, append);
                } catch (IOException e) {
                    throw RT.sneakyThrow(e);
                }
            }
            case 17 -> {
                try {
                    if (a instanceof java.io.Reader r) yield r instanceof BufferedReader ? r : new BufferedReader(r);
                    java.nio.charset.Charset cs = charsetFromOpts(b);
                    InputStream is = (InputStream) javaIoNs.findInternedVar(Symbol.intern("make-input-stream")).invoke(a, b);
                    yield new BufferedReader(new InputStreamReader(is, cs));
                } catch (Exception e) {
                    throw RT.sneakyThrow(e);
                }
            }
            case 18 -> {
                try {
                    if (a instanceof Writer w) yield w instanceof BufferedWriter ? w : new BufferedWriter(w);
                    java.nio.charset.Charset cs = charsetFromOpts(b);
                    OutputStream os = (OutputStream) javaIoNs.findInternedVar(Symbol.intern("make-output-stream")).invoke(a, b);
                    yield new BufferedWriter(new OutputStreamWriter(os, cs));
                } catch (Exception e) {
                    throw RT.sneakyThrow(e);
                }
            }
            case 19 -> new ComposedFixtureFn((Fn) a, (Fn) b);
            case 20 -> {
                Throwable t = (Throwable) a;
                int depth = toInt(b);
                StackTraceElement[] st = t.getStackTrace();
                if (depth >= 0 && depth < st.length) {
                    StackTraceElement s = st[depth];
                    yield PersistentHashMap.create(K_FILE, s.getFileName(), K_LINE, (long) s.getLineNumber());
                }
                yield PersistentHashMap.create(K_FILE, null, K_LINE, null);
            }
            case 21 -> {
                Symbol sym = (Symbol) b;
                Namespace resolveNs = (a instanceof Symbol nsSym) ? Namespace.find(nsSym) : null;
                if (resolveNs == null) resolveNs = RT.currentNS();
                Var v = Compiler.lookupVar(resolveNs, sym, false);
                if (v == null) {
                    PrintWriter err = errWriter();
                    err.println("Unable to resolve " + sym + " to a test function");
                    err.flush();
                    yield null;
                }
                yield testNs.findInternedVar(Symbol.intern("run-test-var")).invoke(v);
            }
            case 22 -> joinStrings(a.toString(), b);
            case 23 -> Reader.readEdnString(a instanceof Map<?, ?> m ? m : null, (String) b);
            case 24 -> ((ClassLoader) b).getResource(a.toString());
            case 25 -> {
                File file = asFileImpl(a);
                if (file == null) yield RT.truthy(b) ? b : Boolean.FALSE;
                if (!file.delete()) {
                    if (RT.truthy(b)) yield b;
                    throw RT.sneakyThrow(new IOException("Couldn't delete " + file));
                }
                yield Boolean.TRUE;
            }
            case 26 -> {
                String str = a.toString();
                int idx = b instanceof Character c ? str.indexOf(c) : str.indexOf(b.toString());
                yield idx < 0 ? null : (long) idx;
            }
            case 27 -> {
                String str = a.toString();
                int idx = b instanceof Character c ? str.lastIndexOf(c) : str.lastIndexOf(b.toString());
                yield idx < 0 ? null : (long) idx;
            }
            case 28 -> PersistentVector.createOwning((Object[]) ((Pattern) b).split(a.toString()));
            case 29 -> joinImpl(a, b, null);
            default -> throw new IllegalStateException("Unknown StdFn2 id: " + id);
        };
    }

    private static Object call3(int id, Object a, Object b, Object c) {
        return switch (id) {
            case 0 -> {
                String str = a.toString();
                if (b instanceof Character ch && c instanceof Character rc) {
                    yield str.replace(ch, rc);
                }
                if (b instanceof CharSequence cs && c instanceof CharSequence rcs) {
                    yield str.replace(cs, rcs);
                }
                if (b instanceof Pattern p) {
                    if (c instanceof Fn fn) {
                        Matcher m = p.matcher(str);
                        StringBuilder sb = new StringBuilder();
                        while (m.find()) {
                            int gc = m.groupCount();
                            Object matchArg;
                            if (gc == 0) {
                                matchArg = m.group();
                            } else {
                                Object[] groups = new Object[gc + 1];
                                for (int i = 0; i <= gc; i++) groups[i] = m.group(i);
                                matchArg = PersistentVector.createOwning(groups);
                            }
                            m.appendReplacement(sb, Matcher.quoteReplacement(String.valueOf(fn.invoke(matchArg))));
                        }
                        m.appendTail(sb);
                        yield sb.toString();
                    }
                    yield p.matcher(str).replaceAll(c.toString());
                }
                throw new IllegalArgumentException("Invalid match type for replace: " + b);
            }
            case 1 -> {
                String str = a.toString();
                if (b instanceof Character ch && c instanceof Character rc) {
                    int idx = str.indexOf(ch);
                    yield idx < 0 ? str : str.substring(0, idx) + rc + str.substring(idx + 1);
                }
                if (b instanceof CharSequence cs) {
                    yield Pattern.compile(Pattern.quote(cs.toString())).matcher(str)
                            .replaceFirst(Matcher.quoteReplacement(c.toString()));
                }
                if (b instanceof Pattern p) {
                    if (c instanceof Fn fn) {
                        Matcher m = p.matcher(str);
                        if (!m.find()) yield str;
                        int gc = m.groupCount();
                        Object matchArg;
                        if (gc == 0) {
                            matchArg = m.group();
                        } else {
                            Object[] groups = new Object[gc + 1];
                            for (int i = 0; i <= gc; i++) groups[i] = m.group(i);
                            matchArg = PersistentVector.createOwning(groups);
                        }
                        StringBuilder sb = new StringBuilder();
                        m.appendReplacement(sb, Matcher.quoteReplacement(String.valueOf(fn.invoke(matchArg))));
                        m.appendTail(sb);
                        yield sb.toString();
                    }
                    yield p.matcher(str).replaceFirst(c.toString());
                }
                throw new IllegalArgumentException("Invalid match type for replace-first: " + b);
            }
            case 2 -> walkImpl((Fn) a, (Fn) b, c);
            case 3 -> {
                String str = a.toString();
                int f = (int) Numbers.toLong(c);
                int idx = b instanceof Character ch ? str.indexOf(ch, f) : str.indexOf(b.toString(), f);
                yield idx < 0 ? null : (long) idx;
            }
            case 4 -> {
                String str = a.toString();
                int f = (int) Numbers.toLong(c);
                int idx = b instanceof Character ch ? str.lastIndexOf(ch, f) : str.lastIndexOf(b.toString(), f);
                yield idx < 0 ? null : (long) idx;
            }
            case 5 -> PersistentVector.createOwning((Object[]) ((Pattern) b).split(a.toString(), (int) Numbers.toLong(c)));
            case 6 -> joinImpl(a, b, c);
            default -> throw new IllegalStateException("Unknown StdFn3 id: " + id);
        };
    }

    private static Object callV(int id, Object[] args) {
        return switch (id) {
            case 0 -> {
                if (args.length == 0) yield PersistentHashSet.EMPTY;
                if (args.length == 1) yield args[0];
                PersistentHashSet.TransientHashSet t;
                int startIdx = 0;
                if (args[0] instanceof PersistentHashSet phs) {
                    t = phs.asTransient();
                    startIdx = 1;
                } else {
                    t = PersistentHashSet.EMPTY.asTransient();
                }
                for (int i = startIdx; i < args.length; i++) {
                    for (ISeq s = RT.seq(args[i]); s != null; s = s.next()) t = t.conj(s.first());
                }
                yield t.persistent();
            }
            case 1 -> {
                if (args.length == 0) throw new clojure.lang.ArityException(0, "clojure.set/intersection");
                if (args.length == 1) yield args[0];
                if (args[0] == null) yield PersistentHashSet.EMPTY;
                for (int i = 1; i < args.length; i++) {
                    if (args[i] == null) yield PersistentHashSet.EMPTY;
                }
                PersistentHashSet.TransientHashSet t = PersistentHashSet.EMPTY.asTransient();
                for (ISeq s = RT.seq(args[0]); s != null; s = s.next()) {
                    Object elem = s.first();
                    boolean inAll = true;
                    for (int i = 1; i < args.length; i++) {
                        boolean has = (args[i] instanceof Set<?> set) ? set.contains(elem) : RT.contains(args[i], elem);
                        if (!has) {
                            inAll = false;
                            break;
                        }
                    }
                    if (inAll) t = t.conj(elem);
                }
                yield t.persistent();
            }
            case 2 -> {
                if (args.length == 0) yield PersistentHashSet.EMPTY;
                if (args[0] == null) yield null;
                Object result = args[0];
                for (int i = 1; i < args.length; i++) {
                    for (ISeq s = RT.seq(args[i]); s != null; s = s.next()) {
                        if (result instanceof PersistentHashSet phs) {
                            result = phs.disjoin(s.first());
                        } else if (result instanceof PersistentTreeSet pts) {
                            result = pts.disjoin(s.first());
                        } else {
                            break;
                        }
                    }
                }
                yield result;
            }
            case 3 -> {
                Var asFileVar = javaIoNs.findInternedVar(Symbol.intern("as-file"));
                if (args.length == 1) yield asFileVar.invoke(args[0]);
                File f = (File) asFileVar.invoke(args[0]);
                for (int i = 1; i < args.length; i++) f = new File(f, args[i].toString());
                yield f;
            }
            case 4 -> {
                Var asFileVar = javaIoNs.findInternedVar(Symbol.intern("as-file"));
                File f = (File) asFileVar.invoke(args[0]);
                for (int i = 1; i < args.length; i++) f = new File(f, args[i].toString());
                File parent = f != null ? f.getParentFile() : null;
                yield parent != null ? parent.mkdirs() : Boolean.FALSE;
            }
            case 5 -> {
                try {
                    Object in = args[0];
                    Object out = args[1];
                    int bufSize = 8192;
                    if (in instanceof InputStream is) {
                        if (out instanceof OutputStream os) {
                            is.transferTo(os);
                        } else if (out instanceof File || out instanceof Path || out instanceof String || out instanceof URI || out instanceof URL) {
                            try (OutputStream os = openOutputStream(out, false)) { is.transferTo(os); }
                        } else if (out instanceof Writer w) {
                            new InputStreamReader(is, StandardCharsets.UTF_8).transferTo(w);
                            w.flush();
                        }
                        yield null;
                    }
                    if (in instanceof java.io.Reader r) {
                        if (out instanceof Writer w) {
                            r.transferTo(w);
                            w.flush();
                        } else if (out instanceof OutputStream os) {
                            Writer w = new OutputStreamWriter(os, StandardCharsets.UTF_8);
                            r.transferTo(w);
                            w.flush();
                        } else {
                            try (Writer w = new BufferedWriter(new OutputStreamWriter(openOutputStream(out, false), StandardCharsets.UTF_8))) {
                                r.transferTo(w);
                            }
                        }
                        yield null;
                    }
                    if (in instanceof byte[] bytes) {
                        if (out instanceof OutputStream os) {
                            os.write(bytes);
                        } else if (out instanceof Writer w) {
                            w.write(new String(bytes, StandardCharsets.UTF_8));
                            w.flush();
                        } else {
                            try (OutputStream os = openOutputStream(out, false)) { os.write(bytes); }
                        }
                        yield null;
                    }
                    if (in instanceof File f) {
                        if (out instanceof OutputStream os) {
                            Files.copy(f.toPath(), os);
                        } else if (out instanceof File of) {
                            Files.copy(f.toPath(), of.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        } else if (out instanceof Writer w) {
                            try (java.io.Reader r = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8)) { r.transferTo(w); w.flush(); }
                        } else {
                            try (OutputStream os = openOutputStream(out, false)) { Files.copy(f.toPath(), os); }
                        }
                        yield null;
                    }
                    if (in instanceof char[] chars) {
                        if (out instanceof Writer w) {
                            w.write(chars);
                            w.flush();
                        } else if (out instanceof OutputStream os) {
                            os.write(new String(chars).getBytes(StandardCharsets.UTF_8));
                        } else {
                            try (Writer w = new BufferedWriter(new OutputStreamWriter(openOutputStream(out, false), StandardCharsets.UTF_8))) {
                                w.write(chars);
                            }
                        }
                        yield null;
                    }
                    if (in instanceof CharSequence cs) {
                        if (out instanceof Writer w) {
                            w.write(cs.toString());
                            w.flush();
                        } else if (out instanceof OutputStream os) {
                            os.write(cs.toString().getBytes(StandardCharsets.UTF_8));
                        } else {
                            try (Writer w = new BufferedWriter(new OutputStreamWriter(openOutputStream(out, false), StandardCharsets.UTF_8))) {
                                w.write(cs.toString());
                            }
                        }
                        yield null;
                    }
                    Var mis = javaIoNs.findInternedVar(Symbol.intern("make-input-stream"));
                    Var mos = javaIoNs.findInternedVar(Symbol.intern("make-output-stream"));
                    try (InputStream is = (InputStream) mis.invoke(in, null);
                         OutputStream os = (OutputStream) mos.invoke(out, null)) {
                        byte[] buf = new byte[bufSize];
                        int n;
                        while ((n = is.read(buf)) >= 0) os.write(buf, 0, n);
                    }
                    yield null;
                } catch (IOException e) {
                    throw RT.sneakyThrow(e);
                }
            }
            case 6 -> {
                List<Object> form = new ArrayList<>();
                form.add(Symbol.intern("clojure.core", "binding"));
                form.add(PersistentVector.createOwning(
                        Symbol.intern("clojure.core", "*out*"),
                        Symbol.intern("clojure.test", "*test-out*")));
                Collections.addAll(form, args);
                yield PersistentList.create(form);
            }
            case 7 -> {
                Symbol name = (Symbol) args[0];
                PersistentHashMap baseMeta = name.meta() != null ? name.meta() : PersistentHashMap.EMPTY;
                Symbol named = name.withMeta(baseMeta.assoc(K_TEST, Boolean.TRUE));
                List<Object> body = new ArrayList<>();
                body.add(Symbol.intern("do"));
                for (int i = 1; i < args.length; i++) body.add(args[i]);
                yield PersistentList.createFromArray(
                        Symbol.intern("defn"), named, PersistentVector.EMPTY, PersistentList.create(body));
            }
            case 8 -> {
                Symbol name = (Symbol) args[0];
                PersistentHashMap baseMeta = name.meta() != null ? name.meta() : PersistentHashMap.EMPTY;
                Symbol named = name.withMeta(baseMeta.assoc(K_TEST, Boolean.TRUE).assoc(Keyword.intern("private"), Boolean.TRUE));
                List<Object> body = new ArrayList<>();
                body.add(Symbol.intern("do"));
                for (int i = 1; i < args.length; i++) body.add(args[i]);
                yield PersistentList.createFromArray(
                        Symbol.intern("defn"), named, PersistentVector.EMPTY, PersistentList.create(body));
            }
            case 9 -> {
                Symbol name = (Symbol) args[0];
                List<Object> body = new ArrayList<>();
                body.add(Symbol.intern("fn"));
                body.add(PersistentVector.EMPTY);
                for (int i = 1; i < args.length; i++) body.add(args[i]);
                yield PersistentList.createFromArray(
                        Symbol.intern("clojure.core", "alter-meta!"),
                        PersistentList.createFromArray(Symbol.intern("var"), name),
                        Symbol.intern("clojure.core", "assoc"),
                        K_TEST,
                        PersistentList.create(body));
            }
            case 10 -> {
                Object defForm = args[0];
                Object defName = RT.second(defForm);
                List<Object> setTestArgs = new ArrayList<>();
                setTestArgs.add(Symbol.intern("clojure.test", "set-test"));
                setTestArgs.add(defName);
                for (int i = 1; i < args.length; i++) setTestArgs.add(args[i]);
                yield PersistentList.createFromArray(
                        Symbol.intern("do"),
                        defForm,
                        PersistentList.create(setTestArgs));
            }
            case 11 -> {
                Object desc = args[0];
                List<Object> body = new ArrayList<>();
                body.add(Symbol.intern("clojure.core", "binding"));
                body.add(PersistentVector.createOwning(
                        Symbol.intern("clojure.test", "*testing-contexts*"),
                        PersistentList.createFromArray(
                                Symbol.intern("clojure.core", "conj"),
                                Symbol.intern("clojure.test", "*testing-contexts*"),
                                desc)));
                for (int i = 1; i < args.length; i++) body.add(args[i]);
                yield PersistentList.create(body);
            }
            case 12 -> {
                Object fixtureType = args[0];
                List<Object> fns = new ArrayList<>();
                for (int i = 1; i < args.length; i++) fns.add(args[i]);
                Keyword metaKey;
                if (K_ONCE.equals(fixtureType)) metaKey = K_ONCE_FIXTURES;
                else if (K_EACH.equals(fixtureType)) metaKey = K_EACH_FIXTURES;
                else throw new IllegalArgumentException("use-fixtures expects :once or :each, got: " + fixtureType);
                Namespace cur = RT.currentNS();
                PersistentHashMap curMeta = cur.meta() != null ? cur.meta() : PersistentHashMap.EMPTY;
                cur.resetMeta(curMeta.assoc(metaKey, PersistentVector.create(fns)));
                yield null;
            }
            case 13 -> {
                if (args.length < 2 || !(args[0] instanceof PersistentVector argv)) {
                    throw new IllegalArgumentException("are requires a parameter vector and template expression");
                }
                Object expr = args[1];
                int arity = argv.count();
                if (arity == 0) {
                    yield args.length == 2
                            ? PersistentList.createFromArray(Symbol.intern("clojure.test", "is"), expr)
                            : Boolean.TRUE;
                }
                if (((args.length - 2) % arity) != 0) {
                    throw new IllegalArgumentException("The number of args doesn't match are's argv.");
                }
                List<Object> body = new ArrayList<>();
                body.add(Symbol.intern("do"));
                for (int i = 2; i < args.length; i += arity) {
                    Map<Symbol, Object> subs = new HashMap<>();
                    for (int j = 0; j < arity; j++) {
                        subs.put(((Symbol) argv.nth(j)).withMeta(null), args[i + j]);
                    }
                    body.add(PersistentList.createFromArray(
                            Symbol.intern("clojure.test", "is"),
                            substituteAreTemplate(expr, subs)));
                }
                yield PersistentList.create(body);
            }
            case 14 -> {
                List<Namespace> targets = new ArrayList<>();
                if (args.length == 0) {
                    targets.add(RT.currentNS());
                } else {
                    for (Object a : args) {
                        Namespace t = a instanceof Namespace n ? n : Namespace.find((Symbol) a);
                        if (t == null) throw new IllegalArgumentException("No namespace: " + a);
                        targets.add(t);
                    }
                }
                long totalTest = 0, totalPass = 0, totalFail = 0, totalErr = 0;
                for (Namespace t : targets) {
                    IPersistentMap m = (IPersistentMap) testNsFn.invoke(t);
                    totalTest += Numbers.toLong(m.valAt(K_TEST, 0L));
                    totalPass += Numbers.toLong(m.valAt(K_PASS, 0L));
                    totalFail += Numbers.toLong(m.valAt(K_FAIL, 0L));
                    totalErr += Numbers.toLong(m.valAt(K_ERROR, 0L));
                }
                PersistentHashMap summary = PersistentHashMap.create(
                        K_TEST, totalTest, K_PASS, totalPass, K_FAIL, totalFail, K_ERROR, totalErr,
                        K_TYPE, K_SUMMARY);
                ((Fn) testReportVar.deref()).invoke(summary);
                yield summary;
            }
            default -> throw new IllegalStateException("Unknown StdFnV id: " + id);
        };
    }
}
