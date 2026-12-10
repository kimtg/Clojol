package cljl.lang;

import cljl.Fn;
import cljl.Keyword;
import cljl.RT;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 32-way Hash Array Mapped Trie (HAMT) persistent map with MapEntry and TransientHashMap.
 */
@SuppressWarnings("serial")
public final class PersistentHashMap extends clojure.lang.PersistentHashMap
        implements IPersistentMap, IObj, IEditableCollection, IHashEq, IKVReduce,
        Map<Object, Object>, Iterable<Map.Entry<Object, Object>>, java.io.Serializable {
    private static final long serialVersionUID = 1L;

    private static final Object NOT_FOUND = new Object();
    private static PersistentHashMap _empty;
    public static PersistentHashMap emptyInstance() {
        PersistentHashMap e = _empty;
        if (e == null) { e = new PersistentHashMap(null, 0, null, false, null); _empty = e; }
        return e;
    }
    public static final PersistentHashMap EMPTY = emptyInstance();

    public final int count;
    public final INode root;
    public final boolean hasNull;
    public final Object nullValue;
    private final PersistentHashMap meta;
    private int hash;
    private volatile boolean hasHash;
    private int hasheq;
    private volatile boolean hasHasheq;

    public PersistentHashMap(PersistentHashMap meta, int count, INode root, boolean hasNull, Object nullValue) {
        this.meta = meta;
        this.count = count;
        this.root = root;
        this.hasNull = hasNull;
        this.nullValue = nullValue;
    }

    public static PersistentHashMap create(Object... init) {
        if (init == null || init.length == 0) return EMPTY;
        if ((init.length & 1) != 0) {
            throw new IllegalArgumentException("No value supplied for key: " + init[init.length - 1]);
        }
        if (init.length == 2) {
            Object k = init[0];
            Object v = init[1];
            if (k == null) {
                return new PersistentHashMap(null, 1, null, true, v);
            }
            int bit = bitpos(RT.hash(k), 0);
            return new PersistentHashMap(null, 1, new BitmapIndexedNode(bit, new Object[]{k, v}), false, null);
        }
        TransientHashMap t = EMPTY.asTransient();
        for (int i = 0; i < init.length; i += 2) {
            t = t.assoc(init[i], init[i + 1]);
        }
        return t.persistent();
    }

    public static PersistentHashMap createWithCheck(Object... init) {
        if (init == null || init.length == 0) return EMPTY;
        if ((init.length & 1) != 0) {
            throw new IllegalArgumentException("No value supplied for key: " + init[init.length - 1]);
        }
        TransientHashMap t = EMPTY.asTransient();
        for (int i = 0; i < init.length; i += 2) {
            if (t.valAt(init[i], NOT_FOUND) != NOT_FOUND) {
                throw new IllegalArgumentException("Duplicate key: " + init[i]);
            }
            t = t.assoc(init[i], init[i + 1]);
        }
        return t.persistent();
    }

    public static PersistentHashMap createWithCheck(List<?> init) {
        if (init == null || init.isEmpty()) return EMPTY;
        return createWithCheck(init.toArray());
    }

    public static PersistentHashMap create(Map<?, ?> other) {
        TransientHashMap t = EMPTY.asTransient();
        for (Map.Entry<?, ?> e : other.entrySet()) {
            t = t.assoc(e.getKey(), e.getValue());
        }
        return t.persistent();
    }

    public static PersistentHashMap createFromMap(Map<?, ?> m) {
        if (m == null || m.isEmpty()) return EMPTY;
        if (m instanceof PersistentHashMap phm) return phm;
        TransientHashMap t = EMPTY.asTransient();
        for (Map.Entry<?, ?> e : m.entrySet()) {
            t = t.assoc(e.getKey(), e.getValue());
        }
        return t.persistent();
    }

    private static final java.lang.ref.ReferenceQueue<PersistentHashMap> ORDER_QUEUE = new java.lang.ref.ReferenceQueue<>();
    private static final java.util.concurrent.ConcurrentHashMap<OrderKey, PersistentArrayMap> META_ORDER =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static final class OrderKey extends java.lang.ref.WeakReference<PersistentHashMap> {
        final int idHash;
        OrderKey(PersistentHashMap m, java.lang.ref.ReferenceQueue<PersistentHashMap> q) {
            super(m, q);
            this.idHash = System.identityHashCode(m);
        }
        @Override public int hashCode() { return idHash; }
        @Override public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof OrderKey ok)) return false;
            PersistentHashMap a = get();
            return a != null && a == ok.get();
        }
    }

    private static void expungeOrderKeys() {
        java.lang.ref.Reference<?> ref;
        while ((ref = ORDER_QUEUE.poll()) != null) {
            META_ORDER.remove(ref);
        }
    }

    public static void recordMetaOrder(PersistentHashMap phm, PersistentArrayMap pam) {
        if (phm == null || pam == null || pam.count() <= 1) return;
        expungeOrderKeys();
        META_ORDER.put(new OrderKey(phm, ORDER_QUEUE), pam);
    }

    public static IPersistentMap orderedView(PersistentHashMap phm) {
        if (phm == null || phm.count <= 1) return phm;
        PersistentArrayMap pam = META_ORDER.get(new OrderKey(phm, null));
        return pam != null ? pam : phm;
    }

    public static PersistentHashMap fromMap(Object m) {
        if (m == null) return null;
        if (m instanceof PersistentHashMap phm) return phm;
        if (m instanceof PersistentArrayMap pam) {
            PersistentHashMap phm = pam.toHashMap();
            if (pam.count() > 1) recordMetaOrder(phm, pam);
            return phm;
        }
        if (m instanceof Map<?, ?> map) return createFromMap(map);
        if (m instanceof clojure.lang.IPersistentMap pm) {
            TransientHashMap t = EMPTY.asTransient();
            for (clojure.lang.ISeq s = pm.seq(); s != null; s = s.next()) {
                Object entry = s.first();
                if (entry instanceof Map.Entry<?, ?> e) {
                    t = t.assoc(e.getKey(), e.getValue());
                }
            }
            return t.persistent();
        }
        throw new IllegalArgumentException("Expected map, got: " + m.getClass().getName());
    }

    @Override
    public int count() {
        return count;
    }

    @Override
    public PersistentHashMap meta() {
        return meta;
    }

    @Override
    public PersistentHashMap withMeta(PersistentHashMap meta) {
        if (this.meta == meta) return this;
        return new PersistentHashMap(meta, count, root, hasNull, nullValue);
    }

    @Override
    public boolean containsKey(Object key) {
        if (key == null) return hasNull;
        return valAt(key, NOT_FOUND) != NOT_FOUND;
    }

    public MapEntry entryAt(Object key) {
        if (key == null) {
            return hasNull ? new MapEntry(null, nullValue) : null;
        }
        Object val = valAt(key, NOT_FOUND);
        return val != NOT_FOUND ? new MapEntry(key, val) : null;
    }

    @Override
    public Object valAt(Object key) {
        return valAt(key, null);
    }

    @Override
    public Object valAt(Object key, Object notFound) {
        if (key == null) return hasNull ? nullValue : notFound;
        INode r = root;
        if (r == null) return notFound;
        if (key instanceof Keyword kw) return valAtKeyword(r, kw, notFound);
        return findIterative(r, RT.hash(key), key, notFound);
    }

    public Object valAtKeyword(Keyword key, Object notFound) {
        INode r = root;
        if (r == null) return notFound;
        return valAtKeyword(r, key, notFound);
    }

    private static Object valAtKeyword(INode r, Keyword key, Object notFound) {
        int hash = key.hasheq;
        int h = hash;
        int shift = 0;
        while (r instanceof ArrayNode an) {
            r = an.array[h & 0x1f];
            if (r == null) return notFound;
            h >>>= 5;
            shift += 5;
        }
        if (r instanceof BitmapIndexedNode node) {
            while (true) {
                int bit = 1 << (h & 0x1f);
                int bitmap = node.bitmap;
                if ((bitmap & bit) == 0) return notFound;
                int idx = Integer.bitCount(bitmap & (bit - 1)) << 1;
                Object[] arr = node.array;
                Object keyOrNull = arr[idx];
                if (keyOrNull == key) return arr[idx + 1];
                if (keyOrNull == null) {
                    Object valOrNode = arr[idx + 1];
                    h >>>= 5;
                    shift += 5;
                    if (valOrNode instanceof BitmapIndexedNode nextNode) {
                        node = nextNode;
                        continue;
                    }
                    return ((INode) valOrNode).find(shift, hash, key, notFound);
                }
                return notFound;
            }
        }
        return r.find(shift, hash, key, notFound);
    }

    private static Object findIterative(INode r, int hash, Object key, Object notFound) {
        int h = hash;
        int shift = 0;
        while (r instanceof ArrayNode an) {
            r = an.array[h & 0x1f];
            if (r == null) return notFound;
            h >>>= 5;
            shift += 5;
        }
        if (r instanceof BitmapIndexedNode node) {
            while (true) {
                int bit = 1 << (h & 0x1f);
                int bitmap = node.bitmap;
                if ((bitmap & bit) == 0) return notFound;
                int idx = Integer.bitCount(bitmap & (bit - 1)) << 1;
                Object[] arr = node.array;
                Object keyOrNull = arr[idx];
                if (keyOrNull == null) {
                    Object valOrNode = arr[idx + 1];
                    h >>>= 5;
                    shift += 5;
                    if (valOrNode instanceof BitmapIndexedNode nextNode) {
                        node = nextNode;
                        continue;
                    }
                    return ((INode) valOrNode).find(shift, hash, key, notFound);
                }
                if (key == keyOrNull || RT.equiv(key, keyOrNull)) {
                    return arr[idx + 1];
                }
                return notFound;
            }
        }
        return r.find(shift, hash, key, notFound);
    }

    @Override
    public PersistentHashMap assoc(Object key, Object val) {
        if (key == null) {
            if (hasNull && RT.equiv(val, nullValue)) return this;
            return new PersistentHashMap(meta, hasNull ? count : count + 1, root, true, val);
        }
        Box addedLeaf = new Box(null);
        INode newroot = (root == null ? BitmapIndexedNode.EMPTY : root)
                .assoc(0, RT.hash(key), key, val, addedLeaf);
        if (newroot == root) return this;
        return new PersistentHashMap(meta, addedLeaf.val == null ? count : count + 1, newroot, hasNull, nullValue);
    }

    public PersistentHashMap cons(Object o) {
        return (PersistentHashMap) RT.conj(this, o);
    }

    public PersistentHashMap empty() {
        return meta == null ? EMPTY : EMPTY.withMeta(meta);
    }

    public PersistentHashMap without(Object key) {
        if (key == null) {
            return hasNull ? new PersistentHashMap(meta, count - 1, root, false, null) : this;
        }
        if (root == null) return this;
        INode newroot = root.without(0, RT.hash(key), key);
        if (newroot == root) return this;
        return new PersistentHashMap(meta, count - 1, newroot, hasNull, nullValue);
    }

    @Override
    public Object invoke(Object key) {
        return valAt(key, null);
    }

    @Override
    public Object invoke(Object key, Object notFound) {
        return valAt(key, notFound);
    }

    @Override
    public ISeq seq() {
        ISeq s = root != null ? root.nodeSeq() : null;
        return hasNull ? new Cons(new MapEntry(null, nullValue), s) : s;
    }

    public TransientHashMap asTransient() {
        return new TransientHashMap(this);
    }

    @Override
    public Object kvreduce(Fn f, Object init) {
        return reduceKV(f, init);
    }

    public Object reduceKV(Fn f, Object init) {
        Object acc = init;
        if (hasNull) {
            acc = f.invoke(acc, null, nullValue);
            if (acc instanceof Reduced r) return r.deref();
        }
        if (root != null) {
            acc = root.kvreduce(f, acc);
            if (acc instanceof Reduced r) return r.deref();
        }
        return acc;
    }

    @Override
    public int hasheq() {
        if (!hasHasheq) {
            int sum = 0;
            for (ISeq s = seq(); s != null; s = s.next()) {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
                sum += Murmur3.mixCollHash(31 * (31 + RT.hash(e.getKey())) + RT.hash(e.getValue()), 2);
            }
            int h = Murmur3.mixCollHash(sum, count);
            this.hasheq = h;
            this.hasHasheq = true;
            return h;
        }
        return this.hasheq;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (obj instanceof clojure.lang.IRecord) return false;
        if (!(obj instanceof Map<?, ?> m)) return false;
        if (count != m.size()) return false;
        try {
            for (ISeq s = seq(); s != null; s = s.next()) {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
                Object k = e.getKey();
                if (m instanceof PersistentHashMap phm) {
                    Object v = phm.valAt(k, NOT_FOUND);
                    if (v == NOT_FOUND || !RT.equiv(e.getValue(), v)) return false;
                } else {
                    if (!m.containsKey(k) || !RT.equiv(e.getValue(), m.get(k))) return false;
                }
            }
        } catch (ClassCastException e) {
            return false;
        }
        return true;
    }

    @Override
    public int hashCode() {
        if (!hasHash) {
            int h = 0;
            for (ISeq s = seq(); s != null; s = s.next()) {
                Map.Entry<?, ?> e = (Map.Entry<?, ?>) s.first();
                h += (RT.hash(e.getKey()) ^ RT.hash(e.getValue()));
            }
            this.hash = h;
            this.hasHash = true;
            return h;
        }
        return this.hash;
    }

    @Override
    public String toString() {
        return RT.printString(this);
    }

    // Map<Object, Object> methods
    @Override public int size() { return count; }
    @Override public boolean isEmpty() { return count == 0; }
    @Override public boolean containsValue(Object value) {
        for (ISeq s = seq(); s != null; s = s.next()) {
            MapEntry e = (MapEntry) s.first();
            if (RT.equiv(e.val, value)) return true;
        }
        return false;
    }
    @Override public Object get(Object key) { return valAt(key); }
    @Override public Object put(Object key, Object value) { throw new UnsupportedOperationException(); }
    @Override public Object remove(Object key) { throw new UnsupportedOperationException(); }
    @Override public void putAll(Map<?, ?> m) { throw new UnsupportedOperationException(); }
    @Override public void clear() { throw new UnsupportedOperationException(); }

    @Override
    public Set<Object> keySet() {
        Set<Object> set = new LinkedHashSet<>(count);
        for (ISeq s = seq(); s != null; s = s.next()) {
            set.add(((MapEntry) s.first()).key);
        }
        return Collections.unmodifiableSet(set);
    }

    @Override
    public Collection<Object> values() {
        List<Object> list = new ArrayList<>(count);
        for (ISeq s = seq(); s != null; s = s.next()) {
            list.add(((MapEntry) s.first()).val);
        }
        return Collections.unmodifiableList(list);
    }

    @Override
    public Set<Map.Entry<Object, Object>> entrySet() {
        Set<Map.Entry<Object, Object>> set = new LinkedHashSet<>(count);
        for (ISeq s = seq(); s != null; s = s.next()) {
            set.add((MapEntry) s.first());
        }
        return Collections.unmodifiableSet(set);
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public Iterator<Map.Entry<Object, Object>> iterator() {
        final ISeq s = seq();
        if (s == null) return Collections.emptyIterator();
        return (Iterator) new ASeq.SeqIterator(s);
    }

    public static final class Box {
        public Object val;
        public Box(Object val) { this.val = val; }
    }

    public interface INode extends java.io.Serializable {
        INode assoc(int shift, int hash, Object key, Object val, Box addedLeaf);
        INode without(int shift, int hash, Object key);
        INode assoc(AtomicReference<Thread> edit, int shift, int hash, Object key, Object val, Box addedLeaf);
        INode without(AtomicReference<Thread> edit, int shift, int hash, Object key, Box removedLeaf);
        Object find(int shift, int hash, Object key, Object notFound);
        ISeq nodeSeq();
        Object kvreduce(Fn f, Object init);
    }

    static int mask(int hash, int shift) {
        return (hash >>> shift) & 0x01f;
    }

    static int bitpos(int hash, int shift) {
        return 1 << mask(hash, shift);
    }

    public static final class BitmapIndexedNode implements INode {
        private static final long serialVersionUID = 1L;
        public static final BitmapIndexedNode EMPTY = new BitmapIndexedNode(null, 0, new Object[0]);

        final transient AtomicReference<Thread> edit;
        int bitmap;
        Object[] array;

        BitmapIndexedNode(int bitmap, Object[] array) {
            this(null, bitmap, array);
        }

        BitmapIndexedNode(AtomicReference<Thread> edit, int bitmap, Object[] array) {
            this.edit = edit;
            this.bitmap = bitmap;
            this.array = array;
        }

        int index(int bit) {
            return Integer.bitCount(bitmap & (bit - 1));
        }

        BitmapIndexedNode ensureEditable(AtomicReference<Thread> edit) {
            if (this.edit == edit) return this;
            return new BitmapIndexedNode(edit, bitmap, array.clone());
        }

        @Override
        public INode assoc(int shift, int hash, Object key, Object val, Box addedLeaf) {
            int bit = bitpos(hash, shift);
            int idx = index(bit);
            if ((bitmap & bit) != 0) {
                Object keyOrNull = array[2 * idx];
                Object valOrNode = array[2 * idx + 1];
                if (keyOrNull == null) {
                    INode n = ((INode) valOrNode).assoc(shift + 5, hash, key, val, addedLeaf);
                    if (n == valOrNode) return this;
                    Object[] newArray = array.clone();
                    newArray[2 * idx + 1] = n;
                    return new BitmapIndexedNode(bitmap, newArray);
                }
                if (key == keyOrNull || RT.equiv(key, keyOrNull)) {
                    if (val == valOrNode) return this;
                    Object[] newArray = array.clone();
                    newArray[2 * idx + 1] = val;
                    return new BitmapIndexedNode(bitmap, newArray);
                }
                addedLeaf.val = addedLeaf;
                Object[] newArray = array.clone();
                newArray[2 * idx] = null;
                newArray[2 * idx + 1] = createNode(shift + 5, keyOrNull, valOrNode, hash, key, val);
                return new BitmapIndexedNode(bitmap, newArray);
            } else {
                int n = Integer.bitCount(bitmap);
                if (n >= 16) {
                    INode[] nodes = new INode[32];
                    int jdx = mask(hash, shift);
                    nodes[jdx] = new BitmapIndexedNode(null, bitpos(hash, shift + 5), new Object[]{key, val});
                    addedLeaf.val = addedLeaf;
                    int j = 0;
                    for (int i = 0; i < 32; i++) {
                        if (((bitmap >>> i) & 1) != 0) {
                            if (array[j] == null) {
                                nodes[i] = (INode) array[j + 1];
                            } else {
                                Object k = array[j];
                                nodes[i] = new BitmapIndexedNode(null, bitpos(RT.hash(k), shift + 5), new Object[]{k, array[j + 1]});
                            }
                            j += 2;
                        }
                    }
                    return new ArrayNode(null, n + 1, nodes);
                }
                Object[] newArray = new Object[2 * (n + 1)];
                System.arraycopy(array, 0, newArray, 0, 2 * idx);
                newArray[2 * idx] = key;
                addedLeaf.val = addedLeaf;
                newArray[2 * idx + 1] = val;
                System.arraycopy(array, 2 * idx, newArray, 2 * (idx + 1), 2 * (n - idx));
                return new BitmapIndexedNode(bitmap | bit, newArray);
            }
        }

        @Override
        public INode assoc(AtomicReference<Thread> edit, int shift, int hash, Object key, Object val, Box addedLeaf) {
            int bit = bitpos(hash, shift);
            int idx = index(bit);
            if ((bitmap & bit) != 0) {
                Object keyOrNull = array[2 * idx];
                Object valOrNode = array[2 * idx + 1];
                if (keyOrNull == null) {
                    INode n = ((INode) valOrNode).assoc(edit, shift + 5, hash, key, val, addedLeaf);
                    if (n == valOrNode) return this;
                    BitmapIndexedNode editable = ensureEditable(edit);
                    editable.array[2 * idx + 1] = n;
                    return editable;
                }
                if (key == keyOrNull || RT.equiv(key, keyOrNull)) {
                    if (val == valOrNode) return this;
                    BitmapIndexedNode editable = ensureEditable(edit);
                    editable.array[2 * idx + 1] = val;
                    return editable;
                }
                addedLeaf.val = addedLeaf;
                BitmapIndexedNode editable = ensureEditable(edit);
                editable.array[2 * idx] = null;
                editable.array[2 * idx + 1] = createNode(edit, shift + 5, keyOrNull, valOrNode, hash, key, val);
                return editable;
            } else {
                int n = Integer.bitCount(bitmap);
                if (n >= 16) {
                    INode[] nodes = new INode[32];
                    int jdx = mask(hash, shift);
                    nodes[jdx] = new BitmapIndexedNode(edit, bitpos(hash, shift + 5), new Object[]{key, val});
                    addedLeaf.val = addedLeaf;
                    int j = 0;
                    for (int i = 0; i < 32; i++) {
                        if (((bitmap >>> i) & 1) != 0) {
                            if (array[j] == null) {
                                nodes[i] = (INode) array[j + 1];
                            } else {
                                Object k = array[j];
                                nodes[i] = new BitmapIndexedNode(edit, bitpos(RT.hash(k), shift + 5), new Object[]{k, array[j + 1]});
                            }
                            j += 2;
                        }
                    }
                    return new ArrayNode(edit, n + 1, nodes);
                }
                BitmapIndexedNode editable = ensureEditable(edit);
                Object[] newArray = new Object[2 * (n + 1)];
                System.arraycopy(editable.array, 0, newArray, 0, 2 * idx);
                newArray[2 * idx] = key;
                addedLeaf.val = addedLeaf;
                newArray[2 * idx + 1] = val;
                System.arraycopy(editable.array, 2 * idx, newArray, 2 * (idx + 1), 2 * (n - idx));
                editable.array = newArray;
                editable.bitmap |= bit;
                return editable;
            }
        }

        @Override
        public INode without(int shift, int hash, Object key) {
            int bit = bitpos(hash, shift);
            if ((bitmap & bit) == 0) return this;
            int idx = index(bit);
            Object keyOrNull = array[2 * idx];
            Object valOrNode = array[2 * idx + 1];
            if (keyOrNull == null) {
                INode n = ((INode) valOrNode).without(shift + 5, hash, key);
                if (n == valOrNode) return this;
                if (n != null) {
                    Object[] newArray = array.clone();
                    newArray[2 * idx + 1] = n;
                    return new BitmapIndexedNode(bitmap, newArray);
                }
                if (bitmap == bit) return null;
                Object[] newArray = new Object[array.length - 2];
                System.arraycopy(array, 0, newArray, 0, 2 * idx);
                System.arraycopy(array, 2 * (idx + 1), newArray, 2 * idx, array.length - 2 * (idx + 1));
                return new BitmapIndexedNode(bitmap ^ bit, newArray);
            }
            if (RT.equiv(key, keyOrNull)) {
                if (bitmap == bit) return null;
                Object[] newArray = new Object[array.length - 2];
                System.arraycopy(array, 0, newArray, 0, 2 * idx);
                System.arraycopy(array, 2 * (idx + 1), newArray, 2 * idx, array.length - 2 * (idx + 1));
                return new BitmapIndexedNode(bitmap ^ bit, newArray);
            }
            return this;
        }

        @Override
        public INode without(AtomicReference<Thread> edit, int shift, int hash, Object key, Box removedLeaf) {
            int bit = bitpos(hash, shift);
            if ((bitmap & bit) == 0) return this;
            int idx = index(bit);
            Object keyOrNull = array[2 * idx];
            Object valOrNode = array[2 * idx + 1];
            if (keyOrNull == null) {
                INode n = ((INode) valOrNode).without(edit, shift + 5, hash, key, removedLeaf);
                if (n == valOrNode) return this;
                BitmapIndexedNode editable = ensureEditable(edit);
                if (n != null) {
                    editable.array[2 * idx + 1] = n;
                    return editable;
                }
                if (editable.bitmap == bit) return null;
                Object[] newArray = new Object[editable.array.length - 2];
                System.arraycopy(editable.array, 0, newArray, 0, 2 * idx);
                System.arraycopy(editable.array, 2 * (idx + 1), newArray, 2 * idx, editable.array.length - 2 * (idx + 1));
                editable.bitmap ^= bit;
                editable.array = newArray;
                return editable;
            }
            if (RT.equiv(key, keyOrNull)) {
                removedLeaf.val = removedLeaf;
                if (bitmap == bit) return null;
                BitmapIndexedNode editable = ensureEditable(edit);
                Object[] newArray = new Object[editable.array.length - 2];
                System.arraycopy(editable.array, 0, newArray, 0, 2 * idx);
                System.arraycopy(editable.array, 2 * (idx + 1), newArray, 2 * idx, editable.array.length - 2 * (idx + 1));
                editable.bitmap ^= bit;
                editable.array = newArray;
                return editable;
            }
            return this;
        }

        @Override
        public Object find(int shift, int hash, Object key, Object notFound) {
            BitmapIndexedNode node = this;
            while (true) {
                int bit = bitpos(hash, shift);
                int bitmap = node.bitmap;
                if ((bitmap & bit) == 0) return notFound;
                int idx = Integer.bitCount(bitmap & (bit - 1));
                Object[] arr = node.array;
                Object keyOrNull = arr[2 * idx];
                Object valOrNode = arr[2 * idx + 1];
                if (keyOrNull == null) {
                    if (valOrNode instanceof BitmapIndexedNode nextNode) {
                        node = nextNode;
                        shift += 5;
                        continue;
                    }
                    return ((INode) valOrNode).find(shift + 5, hash, key, notFound);
                }
                if (key == keyOrNull || RT.equiv(key, keyOrNull)) {
                    return valOrNode;
                }
                return notFound;
            }
        }

        @Override
        public ISeq nodeSeq() {
            return NodeSeq.create(array);
        }

        @Override
        public Object kvreduce(Fn f, Object init) {
            for (int i = 0; i < array.length; i += 2) {
                Object k = array[i];
                Object v = array[i + 1];
                if (k != null) {
                    init = f.invoke(init, k, v);
                } else if (v != null) {
                    init = ((INode) v).kvreduce(f, init);
                }
                if (init instanceof Reduced) return init;
            }
            return init;
        }
    }

    static final class ArrayNode implements INode {
        private static final long serialVersionUID = 1L;
        final transient AtomicReference<Thread> edit;
        int count;
        final INode[] array;

        ArrayNode(AtomicReference<Thread> edit, int count, INode[] array) {
            this.edit = edit;
            this.count = count;
            this.array = array;
        }

        private ArrayNode ensureEditable(AtomicReference<Thread> edit) {
            if (this.edit == edit) return this;
            return new ArrayNode(edit, count, array.clone());
        }

        private INode pack(AtomicReference<Thread> edit, int idx) {
            Object[] newArray = new Object[2 * (count - 1)];
            int j = 1;
            int bitmap = 0;
            for (int i = 0; i < idx; i++) {
                if (array[i] != null) {
                    newArray[j] = array[i];
                    bitmap |= 1 << i;
                    j += 2;
                }
            }
            for (int i = idx + 1; i < array.length; i++) {
                if (array[i] != null) {
                    newArray[j] = array[i];
                    bitmap |= 1 << i;
                    j += 2;
                }
            }
            return new BitmapIndexedNode(edit, bitmap, newArray);
        }

        @Override
        public INode assoc(int shift, int hash, Object key, Object val, Box addedLeaf) {
            int idx = mask(hash, shift);
            INode node = array[idx];
            if (node == null) {
                INode[] newArray = array.clone();
                newArray[idx] = new BitmapIndexedNode(null, bitpos(hash, shift + 5), new Object[]{key, val});
                addedLeaf.val = addedLeaf;
                return new ArrayNode(null, count + 1, newArray);
            }
            INode n = node.assoc(shift + 5, hash, key, val, addedLeaf);
            if (n == node) return this;
            INode[] newArray = array.clone();
            newArray[idx] = n;
            return new ArrayNode(null, count, newArray);
        }

        @Override
        public INode assoc(AtomicReference<Thread> edit, int shift, int hash, Object key, Object val, Box addedLeaf) {
            int idx = mask(hash, shift);
            INode node = array[idx];
            if (node == null) {
                ArrayNode editable = ensureEditable(edit);
                editable.array[idx] = new BitmapIndexedNode(edit, bitpos(hash, shift + 5), new Object[]{key, val});
                editable.count++;
                addedLeaf.val = addedLeaf;
                return editable;
            }
            INode n = node.assoc(edit, shift + 5, hash, key, val, addedLeaf);
            if (n == node) return this;
            ArrayNode editable = ensureEditable(edit);
            editable.array[idx] = n;
            return editable;
        }

        @Override
        public INode without(int shift, int hash, Object key) {
            int idx = mask(hash, shift);
            INode node = array[idx];
            if (node == null) return this;
            INode n = node.without(shift + 5, hash, key);
            if (n == node) return this;
            if (n == null) {
                if (count <= 8) return pack(null, idx);
                INode[] newArray = array.clone();
                newArray[idx] = null;
                return new ArrayNode(null, count - 1, newArray);
            }
            INode[] newArray = array.clone();
            newArray[idx] = n;
            return new ArrayNode(null, count, newArray);
        }

        @Override
        public INode without(AtomicReference<Thread> edit, int shift, int hash, Object key, Box removedLeaf) {
            int idx = mask(hash, shift);
            INode node = array[idx];
            if (node == null) return this;
            INode n = node.without(edit, shift + 5, hash, key, removedLeaf);
            if (n == node) return this;
            if (n == null) {
                if (count <= 8) return pack(edit, idx);
                ArrayNode editable = ensureEditable(edit);
                editable.array[idx] = null;
                editable.count--;
                return editable;
            }
            ArrayNode editable = ensureEditable(edit);
            editable.array[idx] = n;
            return editable;
        }

        @Override
        public Object find(int shift, int hash, Object key, Object notFound) {
            int idx = mask(hash, shift);
            INode node = array[idx];
            if (node == null) return notFound;
            return node.find(shift + 5, hash, key, notFound);
        }

        @Override
        public ISeq nodeSeq() {
            return ArrayNodeSeq.create(array);
        }

        @Override
        public Object kvreduce(Fn f, Object init) {
            for (INode node : array) {
                if (node != null) {
                    init = node.kvreduce(f, init);
                    if (init instanceof Reduced) return init;
                }
            }
            return init;
        }
    }

    static final class ArrayNodeSeq extends ASeq {
        private static final long serialVersionUID = 1L;
        final INode[] nodes;
        final int i;
        final ISeq s;

        ArrayNodeSeq(PersistentHashMap meta, INode[] nodes, int i, ISeq s) {
            super(meta);
            this.nodes = nodes;
            this.i = i;
            this.s = s;
        }

        static ISeq create(INode[] nodes) {
            return create(nodes, 0, null);
        }

        private static ISeq create(INode[] nodes, int i, ISeq s) {
            if (s != null) return new ArrayNodeSeq(null, nodes, i, s);
            for (int j = i; j < nodes.length; j++) {
                if (nodes[j] != null) {
                    ISeq ns = nodes[j].nodeSeq();
                    if (ns != null) return new ArrayNodeSeq(null, nodes, j + 1, ns);
                }
            }
            return null;
        }

        @Override
        public Object first() {
            return s.first();
        }

        @Override
        public ISeq next() {
            return create(nodes, i, s.next());
        }

        @Override
        public ArrayNodeSeq withMeta(PersistentHashMap meta) {
            if (this.meta == meta) return this;
            return new ArrayNodeSeq(meta, nodes, i, s);
        }
    }

    static INode createNodeWithHash(AtomicReference<Thread> edit, int shift,
                                    int key1hash, Object key1, Object val1,
                                    int key2hash, Object key2, Object val2) {
        if (key1hash == key2hash) {
            return new HashCollisionNode(edit, key1hash, 2, new Object[]{key1, val1, key2, val2});
        }
        int b1 = bitpos(key1hash, shift);
        int b2 = bitpos(key2hash, shift);
        if (b1 != b2) {
            Object[] arr = Integer.compareUnsigned(b1, b2) < 0
                    ? new Object[]{key1, val1, key2, val2}
                    : new Object[]{key2, val2, key1, val1};
            return new BitmapIndexedNode(edit, b1 | b2, arr);
        }
        INode child = createNodeWithHash(edit, shift + 5, key1hash, key1, val1, key2hash, key2, val2);
        return new BitmapIndexedNode(edit, b1, new Object[]{null, child});
    }

    static INode createNode(int shift, Object key1, Object val1, int key2hash, Object key2, Object val2) {
        return createNodeWithHash(null, shift, RT.hash(key1), key1, val1, key2hash, key2, val2);
    }

    static INode createNode(AtomicReference<Thread> edit, int shift, Object key1, Object val1, int key2hash, Object key2, Object val2) {
        return createNodeWithHash(edit, shift, RT.hash(key1), key1, val1, key2hash, key2, val2);
    }

    static final class HashCollisionNode implements INode {
        private static final long serialVersionUID = 1L;
        final transient AtomicReference<Thread> edit;
        final int hash;
        int count;
        Object[] array;

        HashCollisionNode(int hash, int count, Object[] array) {
            this(null, hash, count, array);
        }

        HashCollisionNode(AtomicReference<Thread> edit, int hash, int count, Object[] array) {
            this.edit = edit;
            this.hash = hash;
            this.count = count;
            this.array = array;
        }

        HashCollisionNode ensureEditable(AtomicReference<Thread> edit) {
            if (this.edit == edit) return this;
            return new HashCollisionNode(edit, hash, count, array.clone());
        }

        int findIndex(Object key) {
            for (int i = 0; i < 2 * count; i += 2) {
                if (RT.equiv(key, array[i])) return i;
            }
            return -1;
        }

        @Override
        public INode assoc(int shift, int hash, Object key, Object val, Box addedLeaf) {
            if (hash == this.hash) {
                int idx = findIndex(key);
                if (idx != -1) {
                    if (array[idx + 1] == val) return this;
                    Object[] newArray = array.clone();
                    newArray[idx + 1] = val;
                    return new HashCollisionNode(hash, count, newArray);
                }
                Object[] newArray = new Object[2 * (count + 1)];
                System.arraycopy(array, 0, newArray, 0, 2 * count);
                newArray[2 * count] = key;
                newArray[2 * count + 1] = val;
                addedLeaf.val = addedLeaf;
                return new HashCollisionNode(hash, count + 1, newArray);
            }
            return new BitmapIndexedNode(bitpos(this.hash, shift), new Object[]{null, this})
                    .assoc(shift, hash, key, val, addedLeaf);
        }

        @Override
        public INode assoc(AtomicReference<Thread> edit, int shift, int hash, Object key, Object val, Box addedLeaf) {
            if (hash == this.hash) {
                int idx = findIndex(key);
                if (idx != -1) {
                    if (array[idx + 1] == val) return this;
                    HashCollisionNode editable = ensureEditable(edit);
                    editable.array[idx + 1] = val;
                    return editable;
                }
                HashCollisionNode editable = ensureEditable(edit);
                Object[] newArray = new Object[2 * (editable.count + 1)];
                System.arraycopy(editable.array, 0, newArray, 0, 2 * editable.count);
                newArray[2 * editable.count] = key;
                newArray[2 * editable.count + 1] = val;
                editable.array = newArray;
                editable.count++;
                addedLeaf.val = addedLeaf;
                return editable;
            }
            return new BitmapIndexedNode(edit, bitpos(this.hash, shift), new Object[]{null, this})
                    .assoc(edit, shift, hash, key, val, addedLeaf);
        }

        @Override
        public INode without(int shift, int hash, Object key) {
            int idx = findIndex(key);
            if (idx == -1) return this;
            if (count == 1) return null;
            Object[] newArray = new Object[2 * (count - 1)];
            System.arraycopy(array, 0, newArray, 0, idx);
            System.arraycopy(array, idx + 2, newArray, idx, 2 * count - (idx + 2));
            return new HashCollisionNode(hash, count - 1, newArray);
        }

        @Override
        public INode without(AtomicReference<Thread> edit, int shift, int hash, Object key, Box removedLeaf) {
            int idx = findIndex(key);
            if (idx == -1) return this;
            removedLeaf.val = removedLeaf;
            if (count == 1) return null;
            HashCollisionNode editable = ensureEditable(edit);
            Object[] newArray = new Object[2 * (editable.count - 1)];
            System.arraycopy(editable.array, 0, newArray, 0, idx);
            System.arraycopy(editable.array, idx + 2, newArray, idx, 2 * editable.count - (idx + 2));
            editable.array = newArray;
            editable.count--;
            return editable;
        }

        @Override
        public Object find(int shift, int hash, Object key, Object notFound) {
            int idx = findIndex(key);
            if (idx < 0) return notFound;
            return array[idx + 1];
        }

        @Override
        public ISeq nodeSeq() {
            return NodeSeq.create(array);
        }

        @Override
        public Object kvreduce(Fn f, Object init) {
            for (int i = 0; i < 2 * count; i += 2) {
                init = f.invoke(init, array[i], array[i + 1]);
                if (init instanceof Reduced) return init;
            }
            return init;
        }
    }

    public static final class NodeSeq extends ASeq {
        private static final long serialVersionUID = 1L;
        final Object[] array;
        final int i;
        final ISeq s;

        NodeSeq(PersistentHashMap meta, Object[] array, int i, ISeq s) {
            super(meta);
            this.array = array;
            this.i = i;
            this.s = s;
        }

        static ISeq create(Object[] array) {
            return create(array, 0, null);
        }

        private static ISeq create(Object[] array, int i, ISeq s) {
            if (s != null) return new NodeSeq(null, array, i, s);
            for (int j = i; j < array.length; j += 2) {
                if (array[j] != null) return new NodeSeq(null, array, j, null);
                INode node = (INode) array[j + 1];
                if (node != null) {
                    ISeq nodeSeq = node.nodeSeq();
                    if (nodeSeq != null) return new NodeSeq(null, array, j + 2, nodeSeq);
                }
            }
            return null;
        }

        @Override
        public Object first() {
            if (s != null) return s.first();
            return new MapEntry(array[i], array[i + 1]);
        }

        @Override
        public ISeq next() {
            if (s != null) return create(array, i, s.next());
            return create(array, i + 2, null);
        }

        @Override
        public NodeSeq withMeta(PersistentHashMap meta) {
            if (this.meta == meta) return this;
            return new NodeSeq(meta, array, i, s);
        }
    }

    public static final class MapEntry extends clojure.lang.MapEntry
            implements IMapEntry, IPersistentVector, IObj, IHashEq,
            Map.Entry<Object, Object>, List<Object>, RandomAccess, Comparable<Object>, java.io.Serializable {
        private static final long serialVersionUID = 1L;
        public final Object key;
        public final Object val;
        private final PersistentHashMap meta;

        public MapEntry(Object key, Object val) {
            this(null, key, val);
        }

        public MapEntry(PersistentHashMap meta, Object key, Object val) {
            this.meta = meta;
            this.key = key;
            this.val = val;
        }

        @Override public PersistentHashMap meta() { return meta; }
        @Override public MapEntry withMeta(PersistentHashMap m) {
            return m == meta ? this : new MapEntry(m, key, val);
        }

        @Override public Object key() { return key; }
        @Override public Object val() { return val; }
        @Override public Object getKey() { return key; }
        @Override public Object getValue() { return val; }
        @Override public Object setValue(Object value) { throw new UnsupportedOperationException(); }

        @Override
        public Object nth(int i) {
            return switch (i) {
                case 0 -> key;
                case 1 -> val;
                default -> throw new IndexOutOfBoundsException("Index " + i + " out of bounds for MapEntry");
            };
        }

        @Override
        public Object nth(int i, Object notFound) {
            return switch (i) {
                case 0 -> key;
                case 1 -> val;
                default -> notFound;
            };
        }

        public PersistentVector toVector() {
            return PersistentVector.createOwning(key, val);
        }

        @Override public int count() { return 2; }
        @Override public ISeq seq() { return PersistentList.createFromArray(key, val); }
        @Override public ISeq rseq() { return PersistentList.createFromArray(val, key); }
        @Override public Object peek() { return val; }
        @Override public IPersistentStack pop() { return PersistentVector.createOwning(key); }
        @Override public PersistentVector cons(Object o) { return toVector().conj(o); }
        @Override public IPersistentCollection empty() { return PersistentVector.EMPTY; }

        @Override
        public boolean containsKey(Object k) {
            if (k instanceof Integer || k instanceof Long || k instanceof Short || k instanceof Byte) {
                long i = ((Number) k).longValue();
                return i == 0 || i == 1;
            }
            return false;
        }

        @Override public Object valAt(Object k) { return valAt(k, null); }
        @Override public Object valAt(Object k, Object notFound) {
            if (k instanceof Integer || k instanceof Long || k instanceof Short || k instanceof Byte) {
                long i = ((Number) k).longValue();
                if (i == 0) return key;
                if (i == 1) return val;
            }
            return notFound;
        }

        @Override
        public Associative assoc(Object k, Object v) {
            return toVector().assoc(k, v);
        }

        @Override
        public Object invoke(Object arg1) {
            if (arg1 instanceof Number n) return nth(n.intValue());
            throw new IllegalArgumentException("Key must be integer");
        }

        @Override
        public Object invoke(Object arg1, Object notFound) {
            return valAt(arg1, notFound);
        }

        @Override
        public int compareTo(Object o) {
            return toVector().compareTo(o);
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (obj instanceof Map.Entry<?, ?> e) {
                return RT.equiv(key, e.getKey()) && RT.equiv(val, e.getValue());
            }
            return toVector().equals(obj);
        }

        @Override
        public int hasheq() {
            return Murmur3.mixCollHash(31 * (31 + RT.hash(key)) + RT.hash(val), 2);
        }

        @Override
        public int hashCode() {
            return 31 * (31 + RT.hash(key)) + RT.hash(val);
        }

        @Override
        public String toString() {
            return "[" + RT.printString(key) + " " + RT.printString(val) + "]";
        }

        // List methods for seamless vector compatibility
        @Override public int size() { return 2; }
        @Override public boolean isEmpty() { return false; }
        @Override public boolean contains(Object o) { return RT.equiv(key, o) || RT.equiv(val, o); }
        @Override public Iterator<Object> iterator() { return Arrays.asList(key, val).iterator(); }
        @Override public Object[] toArray() { return new Object[]{key, val}; }
        @Override public <T> T[] toArray(T[] a) { return Arrays.asList(key, val).toArray(a); }
        @Override public Object get(int index) { return nth(index); }
        @Override public int indexOf(Object o) { return RT.equiv(key, o) ? 0 : (RT.equiv(val, o) ? 1 : -1); }
        @Override public int lastIndexOf(Object o) { return RT.equiv(val, o) ? 1 : (RT.equiv(key, o) ? 0 : -1); }
        @Override public boolean add(Object e) { throw new UnsupportedOperationException(); }
        @Override public boolean remove(Object o) { throw new UnsupportedOperationException(); }
        @Override public boolean containsAll(Collection<?> c) { return toVector().containsAll(c); }
        @Override public boolean addAll(Collection<?> c) { throw new UnsupportedOperationException(); }
        @Override public boolean addAll(int index, Collection<?> c) { throw new UnsupportedOperationException(); }
        @Override public boolean removeAll(Collection<?> c) { throw new UnsupportedOperationException(); }
        @Override public boolean retainAll(Collection<?> c) { throw new UnsupportedOperationException(); }
        @Override public void clear() { throw new UnsupportedOperationException(); }
        @Override public Object set(int index, Object element) { throw new UnsupportedOperationException(); }
        @Override public void add(int index, Object element) { throw new UnsupportedOperationException(); }
        @Override public Object remove(int index) { throw new UnsupportedOperationException(); }
        @Override public ListIterator<Object> listIterator() { return Arrays.asList(key, val).listIterator(); }
        @Override public ListIterator<Object> listIterator(int index) { return Arrays.asList(key, val).listIterator(index); }
        @Override public List<Object> subList(int fromIndex, int toIndex) { return toVector().subList(fromIndex, toIndex); }
    }

    public static final class TransientHashMap extends Fn implements ITransientMap {
        private final AtomicReference<Thread> edit;
        private INode root;
        private int count;
        private boolean hasNull;
        private Object nullValue;
        private final Box leafFlag = new Box(null);

        TransientHashMap(PersistentHashMap map) {
            this.edit = new AtomicReference<>(Thread.currentThread());
            this.root = map.root;
            this.count = map.count;
            this.hasNull = map.hasNull;
            this.nullValue = map.nullValue;
        }

        private void ensureEditable() {
            if (edit.get() == null) throw new IllegalAccessError("Transient used after persistent! call");
        }

        public TransientHashMap assoc(Object key, Object val) {
            ensureEditable();
            if (key == null) {
                if (nullValue != val) nullValue = val;
                if (!hasNull) {
                    count++;
                    hasNull = true;
                }
                return this;
            }
            leafFlag.val = null;
            INode n = (root == null ? BitmapIndexedNode.EMPTY : root)
                    .assoc(edit, 0, RT.hash(key), key, val, leafFlag);
            if (n != root) root = n;
            if (leafFlag.val != null) count++;
            return this;
        }

        public TransientHashMap without(Object key) {
            ensureEditable();
            if (key == null) {
                if (!hasNull) return this;
                hasNull = false;
                nullValue = null;
                count--;
                return this;
            }
            if (root == null) return this;
            leafFlag.val = null;
            INode n = root.without(edit, 0, RT.hash(key), key, leafFlag);
            if (n != root) root = n;
            if (leafFlag.val != null) count--;
            return this;
        }

        @Override
        public TransientHashMap conj(Object x) {
            ensureEditable();
            if (x == null) return this;
            if (x instanceof Map.Entry<?, ?> e) return assoc(e.getKey(), e.getValue());
            if (x instanceof IPersistentVector v && v.count() == 2) return assoc(v.nth(0), v.nth(1));
            if (x instanceof Map<?, ?> m) {
                TransientHashMap tm = this;
                for (Map.Entry<?, ?> e : m.entrySet()) tm = tm.assoc(e.getKey(), e.getValue());
                return tm;
            }
            throw new IllegalArgumentException("Cannot conj onto transient map: " + x);
        }

        @Override
        public Object valAt(Object key) {
            return valAt(key, null);
        }

        @Override
        public Object valAt(Object key, Object notFound) {
            ensureEditable();
            if (key == null) return hasNull ? nullValue : notFound;
            INode r = root;
            if (r == null) return notFound;
            if (key instanceof Keyword kw) return valAtKeyword(r, kw, notFound);
            return findIterative(r, RT.hash(key), key, notFound);
        }

        @Override
        public int count() {
            ensureEditable();
            return count;
        }

        @Override
        public Object invoke(Object key) {
            return valAt(key, null);
        }

        @Override
        public Object invoke(Object key, Object notFound) {
            return valAt(key, notFound);
        }

        public PersistentHashMap persistent() {
            ensureEditable();
            edit.set(null);
            return new PersistentHashMap(null, count, root, hasNull, nullValue);
        }
    }
}
