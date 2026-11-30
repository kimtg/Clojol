package clojure.asm;

import cljl.RT;
import cljl.TypeFactory;
import java.io.*;
import java.nio.charset.StandardCharsets;

/**
 * Clean-room zero-dependency JVM classfile reader compatible with Clojure's clojure.asm.ClassReader API.
 * Parses the standard JVM classfile structure (constant pool, class header, fields, methods, and attributes
 * including SourceFile, Signature, and Exceptions) and dispatches events to a {@link ClassVisitor}.
 */
public class ClassReader {
    public static final int SKIP_CODE = 1;
    public static final int SKIP_DEBUG = 2;
    public static final int SKIP_FRAMES = 4;
    public static final int EXPAND_FRAMES = 8;

    private final byte[] bytes;

    public ClassReader(byte[] classFile) {
        this.bytes = classFile;
    }

    public ClassReader(InputStream is) throws IOException {
        this.bytes = is.readAllBytes();
    }

    public ClassReader(String className) throws IOException {
        byte[] mem = TypeFactory.getDefinedClassBytes(className);
        if (mem != null) {
            this.bytes = mem;
            return;
        }
        String res = className.replace('.', '/') + ".class";
        InputStream is = RT.baseLoader().getResourceAsStream(res);
        if (is == null) {
            is = ClassLoader.getSystemResourceAsStream(res);
        }
        if (is == null) {
            throw new IOException("Class not found: " + className);
        }
        try (InputStream in = is) {
            this.bytes = in.readAllBytes();
        }
    }

    public void accept(ClassVisitor cv, int parsingOptions) {
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
            int magic = in.readInt();
            if (magic != 0xCAFEBABE) {
                throw new IllegalArgumentException("Invalid JVM classfile magic: 0x" + Integer.toHexString(magic));
            }
            int minor = in.readUnsignedShort();
            int major = in.readUnsignedShort();
            int version = (minor << 16) | major;

            int cpCount = in.readUnsignedShort();
            Object[] cp = new Object[cpCount];
            int[] cpTags = new int[cpCount];
            for (int i = 1; i < cpCount; i++) {
                int tag = in.readUnsignedByte();
                cpTags[i] = tag;
                switch (tag) {
                    case 1 -> cp[i] = in.readUTF(); // Utf8
                    case 3 -> cp[i] = in.readInt(); // Integer
                    case 4 -> cp[i] = in.readFloat(); // Float
                    case 5 -> { cp[i] = in.readLong(); i++; } // Long
                    case 6 -> { cp[i] = in.readDouble(); i++; } // Double
                    case 7, 8, 16, 19, 20 -> cp[i] = in.readUnsignedShort(); // Class, String, MethodType, Module, Package
                    case 9, 10, 11, 12, 17, 18 -> { in.readUnsignedShort(); in.readUnsignedShort(); }
                    case 15 -> { in.readUnsignedByte(); in.readUnsignedShort(); } // MethodHandle
                    default -> throw new IllegalArgumentException("Unsupported constant pool tag: " + tag);
                }
            }

            int access = in.readUnsignedShort();
            String thisName = resolveClassName(cp, in.readUnsignedShort());
            String superName = resolveClassName(cp, in.readUnsignedShort());
            int ifaceCount = in.readUnsignedShort();
            String[] interfaces = new String[ifaceCount];
            for (int i = 0; i < ifaceCount; i++) {
                interfaces[i] = resolveClassName(cp, in.readUnsignedShort());
            }

            int fieldCount = in.readUnsignedShort();
            Object[][] fields = new Object[fieldCount][];
            for (int i = 0; i < fieldCount; i++) {
                int fAccess = in.readUnsignedShort();
                String fName = (String) cp[in.readUnsignedShort()];
                String fDesc = (String) cp[in.readUnsignedShort()];
                String fSig = null;
                Object fVal = null;
                int attrCount = in.readUnsignedShort();
                for (int a = 0; a < attrCount; a++) {
                    String attrName = (String) cp[in.readUnsignedShort()];
                    int attrLen = in.readInt();
                    if ("Signature".equals(attrName) && attrLen == 2) {
                        fSig = (String) cp[in.readUnsignedShort()];
                    } else if ("ConstantValue".equals(attrName) && attrLen == 2) {
                        int idx = in.readUnsignedShort();
                        fVal = cpTags[idx] == 8 ? cp[(Integer) cp[idx]] : cp[idx];
                    } else {
                        skipFully(in, attrLen);
                    }
                }
                fields[i] = new Object[]{fAccess, fName, fDesc, fSig, fVal};
            }

            int methodCount = in.readUnsignedShort();
            Object[][] methods = new Object[methodCount][];
            for (int i = 0; i < methodCount; i++) {
                int mAccess = in.readUnsignedShort();
                String mName = (String) cp[in.readUnsignedShort()];
                String mDesc = (String) cp[in.readUnsignedShort()];
                String mSig = null;
                String[] mEx = null;
                int attrCount = in.readUnsignedShort();
                for (int a = 0; a < attrCount; a++) {
                    String attrName = (String) cp[in.readUnsignedShort()];
                    int attrLen = in.readInt();
                    if ("Signature".equals(attrName) && attrLen == 2) {
                        mSig = (String) cp[in.readUnsignedShort()];
                    } else if ("Exceptions".equals(attrName)) {
                        int exCount = in.readUnsignedShort();
                        mEx = new String[exCount];
                        for (int e = 0; e < exCount; e++) {
                            mEx[e] = resolveClassName(cp, in.readUnsignedShort());
                        }
                    } else {
                        skipFully(in, attrLen);
                    }
                }
                methods[i] = new Object[]{mAccess, mName, mDesc, mSig, mEx};
            }

            String classSig = null;
            String sourceFile = null;
            String sourceDebug = null;
            int classAttrCount = in.readUnsignedShort();
            for (int a = 0; a < classAttrCount; a++) {
                String attrName = (String) cp[in.readUnsignedShort()];
                int attrLen = in.readInt();
                if ("SourceFile".equals(attrName) && attrLen == 2) {
                    sourceFile = (String) cp[in.readUnsignedShort()];
                } else if ("SourceDebugExtension".equals(attrName)) {
                    byte[] dbg = new byte[attrLen];
                    in.readFully(dbg);
                    sourceDebug = new String(dbg, StandardCharsets.UTF_8);
                } else if ("Signature".equals(attrName) && attrLen == 2) {
                    classSig = (String) cp[in.readUnsignedShort()];
                } else {
                    skipFully(in, attrLen);
                }
            }

            cv.visit(version, access, thisName, classSig, superName, interfaces);
            if ((parsingOptions & SKIP_DEBUG) == 0 && (sourceFile != null || sourceDebug != null)) {
                cv.visitSource(sourceFile, sourceDebug);
            }
            for (Object[] f : fields) {
                cv.visitField((Integer) f[0], (String) f[1], (String) f[2], (String) f[3], f[4]);
            }
            for (Object[] m : methods) {
                cv.visitMethod((Integer) m[0], (String) m[1], (String) m[2], (String) m[3], (String[]) m[4]);
            }
            cv.visitEnd();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String resolveClassName(Object[] cp, int classIdx) {
        if (classIdx == 0) return null;
        Object nameIdx = cp[classIdx];
        return nameIdx instanceof Integer i ? (String) cp[i] : null;
    }

    private static void skipFully(DataInputStream in, int len) throws IOException {
        int rem = len;
        while (rem > 0) {
            int skipped = in.skipBytes(rem);
            if (skipped <= 0) {
                if (in.read() == -1) throw new EOFException();
                rem--;
            } else {
                rem -= skipped;
            }
        }
    }
}
