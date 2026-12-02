package cljl;

import cljl.lang.IHashEq;
import cljl.lang.ILookup;
import cljl.lang.PersistentArrayMap;
import cljl.lang.PersistentHashMap;
import java.io.Serializable;
import java.lang.ref.Reference;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.util.concurrent.ConcurrentHashMap;

public final class Keyword extends clojure.lang.Keyword implements cljl.lang.Named, IHashEq, Comparable<Keyword>, Serializable {
    private static final long serialVersionUID = 1L;
    private static final ReferenceQueue<Keyword> RQ = new ReferenceQueue<>();
    private static final ConcurrentHashMap<String, KeywordRef> TABLE = new ConcurrentHashMap<>(512);

    private static final class KeywordRef extends WeakReference<Keyword> {
        final String key;
        KeywordRef(String key, Keyword kw) {
            super(kw, RQ);
            this.key = key;
        }
    }

    private static void clearCache() {
        Reference<? extends Keyword> ref;
        while ((ref = RQ.poll()) != null) {
            if (ref instanceof KeywordRef kr) {
                TABLE.remove(kr.key, kr);
            }
        }
    }

    public final Symbol sym;
    public final int hash;
    public final int hasheq;
    private final String str;

    private Keyword(Symbol sym) {
        this.sym = sym;
        this.str = ":" + sym.toString();
        this.hash = sym.hashCode() + 0x9e3779b9;
        this.hasheq = sym.hasheq() + 0x9e3779b9;
    }

    private Object readResolve() {
        return intern(sym);
    }

    private static Keyword internWithKey(String key, Keyword created) {
        clearCache();
        KeywordRef newRef = new KeywordRef(key, created);
        while (true) {
            KeywordRef existing = TABLE.putIfAbsent(key, newRef);
            if (existing == null) return created;
            Keyword kw = existing.get();
            if (kw != null) return kw;
            if (TABLE.replace(key, existing, newRef)) return created;
        }
    }

    public static Keyword intern(Symbol sym) {
        final Symbol clean = sym.meta() != null ? sym.withMeta(null) : sym;
        String key = clean.toString();
        KeywordRef ref = TABLE.get(key);
        if (ref != null) {
            Keyword kw = ref.get();
            if (kw != null) return kw;
        }
        return internWithKey(key, new Keyword(clean));
    }

    public static Keyword intern(String ns, String name) {
        if (ns == null || ns.isEmpty()) return intern(name);
        String key = ns + "/" + name;
        KeywordRef ref = TABLE.get(key);
        if (ref != null) {
            Keyword kw = ref.get();
            if (kw != null) return kw;
        }
        return internWithKey(key, new Keyword(Symbol.intern(ns, name)));
    }

    public static Keyword intern(String nsname) {
        if (nsname.startsWith(":")) nsname = nsname.substring(1);
        KeywordRef ref = TABLE.get(nsname);
        if (ref != null) {
            Keyword kw = ref.get();
            if (kw != null) return kw;
        }
        return internWithKey(nsname, new Keyword(Symbol.intern(nsname)));
    }

    public static Keyword find(String ns, String name) {
        String key = (ns == null || ns.isEmpty()) ? name : (ns + "/" + name);
        KeywordRef ref = TABLE.get(key);
        return ref != null ? ref.get() : null;
    }

    public String getNamespace() {
        return sym.ns;
    }

    @Override
    public String getName() {
        return sym.name;
    }

    @Override
    public Object invoke(Object coll) {
        if (coll instanceof PersistentHashMap phm) {
            return phm.valAtKeyword(this, null);
        }
        if (coll instanceof PersistentArrayMap pam) {
            return pam.valAtKeyword(this, null);
        }
        if (coll instanceof clojure.lang.ILookup lu) {
            return lu.valAt(this, null);
        }
        return RT.getKeyword(coll, this, null);
    }

    @Override
    public Object throwArity(int n) {
        throw new clojure.lang.ArityException(n, toString());
    }

    @Override
    protected RuntimeException arityError(int n) {
        return new clojure.lang.ArityException(n, toString());
    }

    @Override
    public Object invoke(Object coll, Object notFound) {
        if (coll instanceof PersistentHashMap phm) {
            return phm.valAtKeyword(this, notFound);
        }
        if (coll instanceof PersistentArrayMap pam) {
            return pam.valAtKeyword(this, notFound);
        }
        if (coll instanceof clojure.lang.ILookup lu) {
            return lu.valAt(this, notFound);
        }
        return RT.getKeyword(coll, this, notFound);
    }

    @Override
    public int compareTo(Keyword o) {
        if (this == o) return 0;
        return this.sym.compareTo(o.sym);
    }

    @Override
    public boolean equals(Object o) {
        return this == o;
    }

    @Override
    public int hasheq() {
        return hasheq;
    }

    @Override
    public int hashCode() {
        return hash;
    }

    @Override
    public String toString() {
        return str;
    }
}
