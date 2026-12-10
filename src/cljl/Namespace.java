package cljl;

import cljl.lang.IMeta;
import cljl.lang.IReference;
import cljl.lang.ISeq;
import cljl.lang.PersistentHashMap;
import java.util.Collection;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@SuppressWarnings("serial")
public final class Namespace extends clojure.lang.Namespace implements IMeta, IReference, java.io.Serializable {
    private static final long serialVersionUID = 1L;

    private static final class SerializedNamespace implements java.io.Serializable {
        private static final long serialVersionUID = 1L;
        final Symbol name;
        SerializedNamespace(Symbol name) { this.name = name; }
        private Object readResolve() { return Namespace.findOrCreate(name); }
    }

    private Object writeReplace() {
        return new SerializedNamespace(this.name);
    }

    public interface LazyLoader {
        boolean loadSymbol(Symbol sym);
        void loadAll();
    }

    private static final ConcurrentHashMap<Symbol, Namespace> NAMESPACES = new ConcurrentHashMap<>();
    private static final Keyword PRIVATE_KW = Keyword.intern("private");

    private static final String[] DEFAULT_IMPORT_NAMES = {
            "AbstractMethodError", "Appendable", "ArithmeticException", "ArrayIndexOutOfBoundsException",
            "ArrayStoreException", "AssertionError", "AutoCloseable", "BigDecimal", "BigInteger",
            "Boolean", "BootstrapMethodError", "Byte", "Callable", "CharSequence", "Character",
            "Character$Subset", "Character$UnicodeBlock", "Character$UnicodeScript", "Class",
            "ClassCastException", "ClassCircularityError", "ClassFormatError", "ClassLoader",
            "ClassNotFoundException", "ClassValue", "CloneNotSupportedException", "Cloneable",
            "Comparable", "Compiler", "Deprecated", "Double", "Enum",
            "EnumConstantNotPresentException", "Error", "Exception", "ExceptionInInitializerError",
            "Float", "FunctionalInterface", "IllegalAccessError", "IllegalAccessException",
            "IllegalArgumentException", "IllegalCallerException", "IllegalMonitorStateException",
            "IllegalStateException", "IllegalThreadStateException", "IncompatibleClassChangeError",
            "IndexOutOfBoundsException", "InheritableThreadLocal", "InstantiationError",
            "InstantiationException", "Integer", "InternalError", "InterruptedException",
            "Iterable", "LayerInstantiationException", "LinkageError", "Long", "Math", "Module",
            "ModuleLayer", "NegativeArraySizeException", "NoClassDefFoundError", "NoSuchFieldError",
            "NoSuchFieldException", "NoSuchMethodError", "NoSuchMethodException",
            "NullPointerException", "Number", "NumberFormatException", "Object",
            "OutOfMemoryError", "Override", "Package", "Process", "ProcessBuilder",
            "ProcessHandle", "Readable", "ReflectiveOperationException", "Runnable", "Runtime",
            "RuntimeException", "RuntimePermission", "SafeVarargs", "SecurityException", "Short",
            "StackOverflowError", "StackTraceElement", "StackWalker", "StrictMath", "String",
            "StringBuffer", "StringBuilder", "StringIndexOutOfBoundsException", "SuppressWarnings",
            "System", "Thread", "Thread$State", "Thread$UncaughtExceptionHandler", "ThreadGroup",
            "ThreadLocal", "Throwable", "TypeNotPresentException", "UnknownError",
            "UnsatisfiedLinkError", "UnsupportedClassVersionError", "UnsupportedOperationException",
            "VerifyError", "VirtualMachineError", "Void"
    };

    private static Class<?> resolveDefaultImport(String name) {
        if (name == null || name.isEmpty()) return null;
        char c = name.charAt(0);
        if (c < 'A' || c > 'Z') return null;
        return switch (name) {
            case "AbstractMethodError" -> AbstractMethodError.class;
            case "Appendable" -> Appendable.class;
            case "ArithmeticException" -> ArithmeticException.class;
            case "ArrayIndexOutOfBoundsException" -> ArrayIndexOutOfBoundsException.class;
            case "ArrayStoreException" -> ArrayStoreException.class;
            case "AssertionError" -> AssertionError.class;
            case "AutoCloseable" -> AutoCloseable.class;
            case "BigDecimal" -> java.math.BigDecimal.class;
            case "BigInteger" -> java.math.BigInteger.class;
            case "Boolean" -> Boolean.class;
            case "BootstrapMethodError" -> BootstrapMethodError.class;
            case "Byte" -> Byte.class;
            case "Callable" -> java.util.concurrent.Callable.class;
            case "CharSequence" -> CharSequence.class;
            case "Character" -> Character.class;
            case "Character$Subset" -> Character.Subset.class;
            case "Character$UnicodeBlock" -> Character.UnicodeBlock.class;
            case "Character$UnicodeScript" -> Character.UnicodeScript.class;
            case "Class" -> Class.class;
            case "ClassCastException" -> ClassCastException.class;
            case "ClassCircularityError" -> ClassCircularityError.class;
            case "ClassFormatError" -> ClassFormatError.class;
            case "ClassLoader" -> ClassLoader.class;
            case "ClassNotFoundException" -> ClassNotFoundException.class;
            case "ClassValue" -> ClassValue.class;
            case "CloneNotSupportedException" -> CloneNotSupportedException.class;
            case "Cloneable" -> Cloneable.class;
            case "Comparable" -> Comparable.class;
            case "Compiler" -> Compiler.class;
            case "Deprecated" -> Deprecated.class;
            case "Double" -> Double.class;
            case "Enum" -> Enum.class;
            case "EnumConstantNotPresentException" -> EnumConstantNotPresentException.class;
            case "Error" -> Error.class;
            case "Exception" -> Exception.class;
            case "ExceptionInInitializerError" -> ExceptionInInitializerError.class;
            case "Float" -> Float.class;
            case "FunctionalInterface" -> FunctionalInterface.class;
            case "IllegalAccessError" -> IllegalAccessError.class;
            case "IllegalAccessException" -> IllegalAccessException.class;
            case "IllegalArgumentException" -> IllegalArgumentException.class;
            case "IllegalCallerException" -> IllegalCallerException.class;
            case "IllegalMonitorStateException" -> IllegalMonitorStateException.class;
            case "IllegalStateException" -> IllegalStateException.class;
            case "IllegalThreadStateException" -> IllegalThreadStateException.class;
            case "IncompatibleClassChangeError" -> IncompatibleClassChangeError.class;
            case "IndexOutOfBoundsException" -> IndexOutOfBoundsException.class;
            case "InheritableThreadLocal" -> InheritableThreadLocal.class;
            case "InstantiationError" -> InstantiationError.class;
            case "InstantiationException" -> InstantiationException.class;
            case "Integer" -> Integer.class;
            case "InternalError" -> InternalError.class;
            case "InterruptedException" -> InterruptedException.class;
            case "Iterable" -> Iterable.class;
            case "LayerInstantiationException" -> LayerInstantiationException.class;
            case "LinkageError" -> LinkageError.class;
            case "Long" -> Long.class;
            case "Math" -> Math.class;
            case "Module" -> Module.class;
            case "ModuleLayer" -> ModuleLayer.class;
            case "NegativeArraySizeException" -> NegativeArraySizeException.class;
            case "NoClassDefFoundError" -> NoClassDefFoundError.class;
            case "NoSuchFieldError" -> NoSuchFieldError.class;
            case "NoSuchFieldException" -> NoSuchFieldException.class;
            case "NoSuchMethodError" -> NoSuchMethodError.class;
            case "NoSuchMethodException" -> NoSuchMethodException.class;
            case "NullPointerException" -> NullPointerException.class;
            case "Number" -> Number.class;
            case "NumberFormatException" -> NumberFormatException.class;
            case "Object" -> Object.class;
            case "OutOfMemoryError" -> OutOfMemoryError.class;
            case "Override" -> Override.class;
            case "Package" -> Package.class;
            case "Process" -> Process.class;
            case "ProcessBuilder" -> ProcessBuilder.class;
            case "ProcessHandle" -> ProcessHandle.class;
            case "Readable" -> Readable.class;
            case "ReflectiveOperationException" -> ReflectiveOperationException.class;
            case "Runnable" -> Runnable.class;
            case "Runtime" -> Runtime.class;
            case "RuntimeException" -> RuntimeException.class;
            case "RuntimePermission" -> RuntimePermission.class;
            case "SafeVarargs" -> SafeVarargs.class;
            case "SecurityException" -> SecurityException.class;
            case "Short" -> Short.class;
            case "StackOverflowError" -> StackOverflowError.class;
            case "StackTraceElement" -> StackTraceElement.class;
            case "StackWalker" -> StackWalker.class;
            case "StrictMath" -> StrictMath.class;
            case "String" -> String.class;
            case "StringBuffer" -> StringBuffer.class;
            case "StringBuilder" -> StringBuilder.class;
            case "StringIndexOutOfBoundsException" -> StringIndexOutOfBoundsException.class;
            case "SuppressWarnings" -> SuppressWarnings.class;
            case "System" -> System.class;
            case "Thread" -> Thread.class;
            case "Thread$State" -> Thread.State.class;
            case "Thread$UncaughtExceptionHandler" -> Thread.UncaughtExceptionHandler.class;
            case "ThreadGroup" -> ThreadGroup.class;
            case "ThreadLocal" -> ThreadLocal.class;
            case "Throwable" -> Throwable.class;
            case "TypeNotPresentException" -> TypeNotPresentException.class;
            case "UnknownError" -> UnknownError.class;
            case "UnsatisfiedLinkError" -> UnsatisfiedLinkError.class;
            case "UnsupportedClassVersionError" -> UnsupportedClassVersionError.class;
            case "UnsupportedOperationException" -> UnsupportedOperationException.class;
            case "VerifyError" -> VerifyError.class;
            case "VirtualMachineError" -> VirtualMachineError.class;
            case "Void" -> Void.class;
            default -> null;
        };
    }

    private static final class MacroAdapterFn extends Fn.NamedFn {
        private final Fn fn;

        MacroAdapterFn(String name, Fn fn) {
            super(name);
            this.fn = fn;
        }

        @Override public Object invoke() { throw arityError(0); }
        @Override public Object invoke(Object a) { throw arityError(1); }
        @Override public Object invoke(Object a, Object b) { return fn.invoke(); }
        @Override public Object invoke(Object a, Object b, Object c) { return fn.invoke(c); }
        @Override public Object invoke(Object a, Object b, Object c, Object d) { return fn.invoke(c, d); }

        @Override
        public Object invokeVarargs(Object[] args) {
            if (args.length < 2) {
                throw new IllegalArgumentException("Wrong number of args (" + args.length + ") passed to macro: " + getName());
            }
            int n = args.length - 2;
            return switch (n) {
                case 0 -> fn.invoke();
                case 1 -> fn.invoke(args[2]);
                case 2 -> fn.invoke(args[2], args[3]);
                case 3 -> fn.invoke(args[2], args[3], args[4]);
                case 4 -> fn.invoke(args[2], args[3], args[4], args[5]);
                default -> {
                    Object[] userArgs = new Object[n];
                    System.arraycopy(args, 2, userArgs, 0, n);
                    yield fn.applyTo(userArgs);
                }
            };
        }
    }

    public final Symbol name;
    private final ConcurrentHashMap<Symbol, Object> mappings;
    private final ConcurrentHashMap<Symbol, Namespace> aliases = new ConcurrentHashMap<>(16);
    private PersistentHashMap meta;
    private volatile LazyLoader lazyLoader;
    private volatile Namespace virtualReferNs;
    private volatile Set<Symbol> virtualExcluded;
    private volatile boolean virtualMaterialized;
    private volatile Set<Symbol> defaultImportsExcluded;
    private volatile boolean defaultImportsMaterialized;

    private Namespace(Symbol name) {
        this.name = name;
        this.meta = name.meta();
        int cap = "clojure.core".equals(name.name) ? 1024 : 16;
        this.mappings = new ConcurrentHashMap<>(cap);
    }

    void setLazyLoader(LazyLoader loader) {
        this.lazyLoader = loader;
    }

    public static Namespace findOrCreate(Symbol name) {
        Symbol key = name.withMeta(null);
        Namespace existing = NAMESPACES.get(key);
        if (existing != null) return existing;
        Namespace created = new Namespace(key);
        Namespace prev = NAMESPACES.putIfAbsent(key, created);
        return prev != null ? prev : created;
    }

    public static Namespace findOrCreate(String name) {
        return findOrCreate(Symbol.intern(name));
    }

    /** Create a Namespace placeholder for :as-alias without registering in NAMESPACES. */
    public static Namespace createAliasNamespace(Symbol name) {
        Symbol key = name.withMeta(null);
        Namespace existing = NAMESPACES.get(key);
        if (existing != null) return existing;
        return new Namespace(key);
    }

    public static Namespace find(Symbol name) {
        return NAMESPACES.get(name.withMeta(null));
    }

    public static Namespace find(String name) {
        return find(Symbol.intern(name));
    }

    public static Namespace remove(Symbol name) {
        if ("clojure.core".equals(name.name)) {
            throw new IllegalArgumentException("Cannot remove clojure.core namespace");
        }
        return NAMESPACES.remove(name.withMeta(null));
    }

    public static Collection<Namespace> all() {
        return NAMESPACES.values();
    }

    private static void printErrLine(String msg) {
        try {
            Object errObj = RT.ERR != null ? RT.ERR.get() : null;
            if (errObj instanceof java.io.Writer w) {
                w.write(msg);
                w.write('\n');
                w.flush();
            } else {
                System.err.println(msg);
            }
        } catch (java.io.IOException ignored) {}
    }

    public Var intern(Symbol sym) {
        if (sym.ns != null) {
            throw new IllegalArgumentException("Can't intern namespace-qualified symbol: " + sym);
        }
        Symbol key = sym.withMeta(null);
        LazyLoader ll = this.lazyLoader;
        if (ll != null && !mappings.containsKey(key)) {
            ll.loadSymbol(key);
        }
        Object prevMapped = getMapping(key);
        Set<Symbol> excl = this.virtualExcluded;
        if (excl != null) {
            excl.remove(key);
        }
        Var v = null;
        while (v == null) {
            Object existing = mappings.get(key);
            if (existing instanceof Var ev && ev.ns == this) {
                v = ev;
            } else if (existing == null) {
                Var created = new Var(this, key);
                Object prev = mappings.putIfAbsent(key, created);
                if (prev == null) {
                    v = created;
                    if (prevMapped instanceof Var pv && pv.ns != this) {
                        printErrLine("WARNING: " + key + " already refers to: " + pv
                                + " in namespace: " + this.name + ", being replaced by: " + created);
                    }
                } else if (prev instanceof Var pv && pv.ns == this) {
                    v = pv;
                }
            } else {
                Var created = new Var(this, key);
                if (mappings.replace(key, existing, created)) {
                    v = created;
                    if (existing instanceof Var pv && pv.ns != this) {
                        printErrLine("WARNING: " + key + " already refers to: " + pv
                                + " in namespace: " + this.name + ", being replaced by: " + created);
                    }
                }
            }
        }
        if (sym.meta() != null) {
            v.mergeMeta(sym.meta());
        }
        return v;
    }

    public Var intern(String name, Object val) {
        Var v = intern(Symbol.intern(name));
        v.bindRoot(val);
        return v;
    }

    public Var internMacro(String name, Fn fn) {
        Var v = intern(Symbol.intern(name));
        // Java-defined macros take only user args; adapt them to Clojure's (&form &env & args) calling convention.
        v.bindRoot(new MacroAdapterFn(name, fn));
        v.setMacro();
        return v;
    }

    public Var internRawMacro(String name, Fn fn) {
        Var v = intern(Symbol.intern(name));
        v.bindRoot(fn);
        v.setMacro();
        return v;
    }

    public Var refer(Symbol sym, Var var) {
        Symbol key = sym.withMeta(null);
        Object existing = getMapping(key);
        if (existing == var) {
            Set<Symbol> excl = this.virtualExcluded;
            if (excl != null) excl.remove(key);
            mappings.put(key, var);
            return var;
        }
        if (existing instanceof Var ev) {
            if (ev.ns == this && ev.sym.equals(key)) {
                printErrLine("REJECTED: " + key + " already refers to: " + ev + " in namespace: " + this.name);
                return ev;
            }
            if (ev.ns == RT.CLOJURE_NS || ev.ns == this) {
                printErrLine("WARNING: " + key + " already refers to: " + ev
                        + " in namespace: " + this.name + ", being replaced by: " + var);
            } else {
                throw new IllegalStateException(key + " already refers to: " + existing + " in namespace: " + this.name);
            }
        } else if (existing instanceof Class<?>) {
            throw new IllegalStateException(key + " already refers to: " + existing + " in namespace: " + this.name);
        }
        Set<Symbol> excl = this.virtualExcluded;
        if (excl != null) excl.remove(key);
        mappings.put(key, var);
        return var;
    }

    public void referAll(Namespace other) {
        if (other == RT.CLOJURE_NS && this != RT.CLOJURE_NS) {
            synchronized (this) {
                this.virtualReferNs = other;
                this.virtualMaterialized = false;
                this.virtualExcluded = null;
            }
            return;
        }
        for (Map.Entry<Symbol, Object> e : other.getMappings().entrySet()) {
            if (e.getValue() instanceof Var v && v.ns == other) {
                boolean isPrivate = RT.truthy(v.meta().valAt(PRIVATE_KW));
                if (!isPrivate) {
                    refer(e.getKey(), v);
                }
            }
        }
    }

    public Class<?> importClass(Symbol sym, Class<?> c) {
        Symbol key = sym.withMeta(null);
        Set<Symbol> excl = this.virtualExcluded;
        if (excl != null) excl.remove(key);
        Set<Symbol> defExcl = this.defaultImportsExcluded;
        if (defExcl != null) defExcl.remove(key);
        mappings.put(key, c);
        return c;
    }

    public Class<?> importClass(Class<?> c) {
        String cname = c.getName();
        int dot = cname.lastIndexOf('.');
        String shortName = dot >= 0 ? cname.substring(dot + 1) : cname;
        return importClass(Symbol.intern(shortName), c);
    }

    public void addAlias(Symbol alias, Namespace ns) {
        if (alias == null || ns == null) {
            throw new NullPointerException("Expecting Symbol + Namespace");
        }
        Symbol key = alias.withMeta(null);
        Namespace existing = aliases.get(key);
        if (existing != null && !existing.name.equals(ns.name)) {
            throw new IllegalStateException("Alias " + key + " already exists in namespace " + this.name + ", aliasing " + existing.name);
        }
        aliases.put(key, ns);
    }

    public void removeAlias(Symbol alias) {
        aliases.remove(alias.withMeta(null));
    }

    public Namespace lookupAlias(Symbol alias) {
        return aliases.get(alias.withMeta(null));
    }

    public Object getMapping(Symbol name) {
        Symbol key = name.withMeta(null);
        Object o = mappings.get(key);
        if (o != null) return o;
        if (!defaultImportsMaterialized) {
            Class<?> defCls = resolveDefaultImport(key.name);
            if (defCls != null) {
                Set<Symbol> defExcl = this.defaultImportsExcluded;
                if (defExcl == null || !defExcl.contains(key)) {
                    return defCls;
                }
            }
        }
        LazyLoader ll = this.lazyLoader;
        if (ll != null && ll.loadSymbol(key)) {
            o = mappings.get(key);
            if (o != null) return o;
        }
        Namespace vns = this.virtualReferNs;
        if (vns != null && !virtualMaterialized) {
            Set<Symbol> excl = this.virtualExcluded;
            if (excl == null || !excl.contains(key)) {
                Object coreObj = vns.getMapping(key);
                if (coreObj instanceof Var v && v.ns == vns && !RT.truthy(v.meta().valAt(PRIVATE_KW))) {
                    return v;
                }
            }
        }
        return null;
    }

    public Var findInternedVar(Symbol sym) {
        Symbol key = sym.withMeta(null);
        Object o = mappings.get(key);
        if (o instanceof Var v && v.ns == this) return v;
        if (o == null) {
            LazyLoader ll = this.lazyLoader;
            if (ll != null && ll.loadSymbol(key)) {
                o = mappings.get(key);
                if (o instanceof Var v && v.ns == this) return v;
            }
        }
        return null;
    }

    public Var findExistingInternedVar(Symbol sym) {
        Symbol key = sym.withMeta(null);
        Object o = mappings.get(key);
        return (o instanceof Var v && v.ns == this) ? v : null;
    }

    public void unmap(Symbol sym) {
        Symbol key = sym.withMeta(null);
        mappings.remove(key);
        if (!defaultImportsMaterialized && resolveDefaultImport(key.name) != null) {
            Set<Symbol> defExcl = this.defaultImportsExcluded;
            if (defExcl == null) {
                synchronized (this) {
                    defExcl = this.defaultImportsExcluded;
                    if (defExcl == null) {
                        defExcl = ConcurrentHashMap.newKeySet();
                        this.defaultImportsExcluded = defExcl;
                    }
                }
            }
            defExcl.add(key);
        }
        if (virtualReferNs != null && !virtualMaterialized) {
            Set<Symbol> excl = this.virtualExcluded;
            if (excl == null) {
                synchronized (this) {
                    excl = this.virtualExcluded;
                    if (excl == null) {
                        excl = ConcurrentHashMap.newKeySet();
                        this.virtualExcluded = excl;
                    }
                }
            }
            excl.add(key);
        }
    }

    private void materializeIfNeeded() {
        if (!defaultImportsMaterialized) {
            synchronized (this) {
                if (!defaultImportsMaterialized) {
                    Set<Symbol> defExcl = this.defaultImportsExcluded;
                    for (String n : DEFAULT_IMPORT_NAMES) {
                        Symbol s = Symbol.intern(n);
                        if (defExcl != null && defExcl.contains(s)) continue;
                        Class<?> c = resolveDefaultImport(n);
                        if (c != null) {
                            mappings.putIfAbsent(s, c);
                        }
                    }
                    this.defaultImportsMaterialized = true;
                    this.defaultImportsExcluded = null;
                }
            }
        }
        LazyLoader ll = this.lazyLoader;
        if (ll != null) {
            synchronized (this) {
                ll = this.lazyLoader;
                if (ll != null) {
                    this.lazyLoader = null;
                    ll.loadAll();
                }
            }
        }
        Namespace vns = this.virtualReferNs;
        if (vns != null && !virtualMaterialized) {
            synchronized (this) {
                if (this.virtualReferNs != null && !virtualMaterialized) {
                    Set<Symbol> excl = this.virtualExcluded;
                    for (Map.Entry<Symbol, Object> e : vns.getMappings().entrySet()) {
                        if (e.getValue() instanceof Var v && v.ns == vns) {
                            if (excl != null && excl.contains(e.getKey())) continue;
                            if (!RT.truthy(v.meta().valAt(PRIVATE_KW))) {
                                mappings.putIfAbsent(e.getKey(), v);
                            }
                        }
                    }
                    this.virtualMaterialized = true;
                    this.virtualReferNs = null;
                    this.virtualExcluded = null;
                }
            }
        }
    }

    public Symbol getName() {
        return name;
    }

    public Map<Symbol, Object> getMappings() {
        materializeIfNeeded();
        return mappings;
    }

    public Map<Symbol, Namespace> getAliases() {
        return aliases;
    }

    @Override
    public PersistentHashMap meta() {
        return meta;
    }

    @Override
    public PersistentHashMap resetMeta(PersistentHashMap m) {
        this.meta = m != null ? m : PersistentHashMap.EMPTY;
        return this.meta;
    }

    @Override
    public synchronized PersistentHashMap alterMeta(Fn alter, ISeq args) {
        Object[] callArgs = new Object[1 + RT.count(args)];
        callArgs[0] = this.meta;
        int i = 1;
        for (ISeq s = args; s != null; s = s.next()) callArgs[i++] = s.first();
        this.meta = PersistentHashMap.fromMap(alter.applyTo(callArgs));
        return this.meta;
    }

    @Override
    public String toString() {
        return name.toString();
    }
}
