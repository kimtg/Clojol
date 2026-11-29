package clojure.lang;

import cljl.lang.PersistentVector;

/**
 * Compatibility implementation of Clojure's small tuple factory clojure.lang.Tuple.
 */
public final class Tuple {
    private Tuple() {}

    public static IPersistentVector create() {
        return PersistentVector.EMPTY;
    }

    public static IPersistentVector create(Object v0) {
        return PersistentVector.createOwning(v0);
    }

    public static IPersistentVector create(Object v0, Object v1) {
        return PersistentVector.createOwning(v0, v1);
    }

    public static IPersistentVector create(Object v0, Object v1, Object v2) {
        return PersistentVector.createOwning(v0, v1, v2);
    }

    public static IPersistentVector create(Object v0, Object v1, Object v2, Object v3) {
        return PersistentVector.createOwning(v0, v1, v2, v3);
    }

    public static IPersistentVector create(Object v0, Object v1, Object v2, Object v3, Object v4) {
        return PersistentVector.createOwning(v0, v1, v2, v3, v4);
    }

    public static IPersistentVector create(Object v0, Object v1, Object v2, Object v3, Object v4, Object v5) {
        return PersistentVector.createOwning(v0, v1, v2, v3, v4, v5);
    }
}
