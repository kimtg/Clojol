package clojure.asm;

/**
 * Clean-room ASM ClassVisitor base class for Clojure bytecode inspection interop.
 */
public abstract class ClassVisitor {
    protected final int api;
    protected ClassVisitor cv;

    public ClassVisitor(int api) {
        this(api, null);
    }

    public ClassVisitor(int api, ClassVisitor cv) {
        this.api = api;
        this.cv = cv;
    }

    public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
        if (cv != null) cv.visit(version, access, name, signature, superName, interfaces);
    }

    public void visitSource(String source, String debug) {
        if (cv != null) cv.visitSource(source, debug);
    }

    public Object visitField(int access, String name, String descriptor, String signature, Object value) {
        return cv != null ? cv.visitField(access, name, descriptor, signature, value) : null;
    }

    public Object visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
        return cv != null ? cv.visitMethod(access, name, descriptor, signature, exceptions) : null;
    }

    public void visitEnd() {
        if (cv != null) cv.visitEnd();
    }
}
