package clojure.lang;

import java.lang.reflect.Array;
import java.util.Iterator;
import java.util.NoSuchElementException;

/**
 * Clean-room clojure.lang.ArrayIter supporting Object[] and primitive arrays.
 */
public class ArrayIter implements Iterator<Object> {
    public static final Iterator<Object> EMPTY_ITERATOR = new Iterator<>() {
        @Override public boolean hasNext() { return false; }
        @Override public Object next() { throw new NoSuchElementException(); }
        @Override public void remove() { throw new UnsupportedOperationException("remove() not supported"); }
    };

    private final Object[] array;
    private int i;

    public static Iterator<?> create() {
        return EMPTY_ITERATOR;
    }

    public static Iterator<?> create(Object... array) {
        if (array == null || array.length == 0) return EMPTY_ITERATOR;
        return new ArrayIter(array, 0);
    }

    public static Iterator<?> createFromObject(Object array) {
        if (array == null || Array.getLength(array) == 0) return EMPTY_ITERATOR;
        Class<?> c = array.getClass();
        if (c == int[].class) return new ArrayIter_int((int[]) array, 0);
        if (c == float[].class) return new ArrayIter_float((float[]) array, 0);
        if (c == double[].class) return new ArrayIter_double((double[]) array, 0);
        if (c == long[].class) return new ArrayIter_long((long[]) array, 0);
        if (c == byte[].class) return new ArrayIter_byte((byte[]) array, 0);
        if (c == char[].class) return new ArrayIter_char((char[]) array, 0);
        if (c == short[].class) return new ArrayIter_short((short[]) array, 0);
        if (c == boolean[].class) return new ArrayIter_boolean((boolean[]) array, 0);
        return new ArrayIter(array, 0);
    }

    ArrayIter(Object array, int i) {
        this.array = (Object[]) array;
        this.i = i;
    }

    @Override public boolean hasNext() { return array != null && i < array.length; }
    @Override public Object next() {
        if (array != null && i < array.length) return array[i++];
        throw new NoSuchElementException();
    }
    @Override public void remove() { throw new UnsupportedOperationException("remove() not supported"); }

    public static class ArrayIter_int implements Iterator<Long> {
        private final int[] array;
        private int i;
        ArrayIter_int(int[] array, int i) { this.array = array; this.i = i; }
        @Override public boolean hasNext() { return array != null && i < array.length; }
        @Override public Long next() {
            if (array != null && i < array.length) return Long.valueOf(array[i++]);
            throw new NoSuchElementException();
        }
        @Override public void remove() { throw new UnsupportedOperationException("remove() not supported"); }
    }

    public static class ArrayIter_float implements Iterator<Double> {
        private final float[] array;
        private int i;
        ArrayIter_float(float[] array, int i) { this.array = array; this.i = i; }
        @Override public boolean hasNext() { return array != null && i < array.length; }
        @Override public Double next() {
            if (array != null && i < array.length) return Double.valueOf(array[i++]);
            throw new NoSuchElementException();
        }
        @Override public void remove() { throw new UnsupportedOperationException("remove() not supported"); }
    }

    public static class ArrayIter_double implements Iterator<Double> {
        private final double[] array;
        private int i;
        ArrayIter_double(double[] array, int i) { this.array = array; this.i = i; }
        @Override public boolean hasNext() { return array != null && i < array.length; }
        @Override public Double next() {
            if (array != null && i < array.length) return array[i++];
            throw new NoSuchElementException();
        }
        @Override public void remove() { throw new UnsupportedOperationException("remove() not supported"); }
    }

    public static class ArrayIter_long implements Iterator<Long> {
        private final long[] array;
        private int i;
        ArrayIter_long(long[] array, int i) { this.array = array; this.i = i; }
        @Override public boolean hasNext() { return array != null && i < array.length; }
        @Override public Long next() {
            if (array != null && i < array.length) return Long.valueOf(array[i++]);
            throw new NoSuchElementException();
        }
        @Override public void remove() { throw new UnsupportedOperationException("remove() not supported"); }
    }

    public static class ArrayIter_byte implements Iterator<Byte> {
        private final byte[] array;
        private int i;
        ArrayIter_byte(byte[] array, int i) { this.array = array; this.i = i; }
        @Override public boolean hasNext() { return array != null && i < array.length; }
        @Override public Byte next() {
            if (array != null && i < array.length) return array[i++];
            throw new NoSuchElementException();
        }
        @Override public void remove() { throw new UnsupportedOperationException("remove() not supported"); }
    }

    public static class ArrayIter_char implements Iterator<Character> {
        private final char[] array;
        private int i;
        ArrayIter_char(char[] array, int i) { this.array = array; this.i = i; }
        @Override public boolean hasNext() { return array != null && i < array.length; }
        @Override public Character next() {
            if (array != null && i < array.length) return array[i++];
            throw new NoSuchElementException();
        }
        @Override public void remove() { throw new UnsupportedOperationException("remove() not supported"); }
    }

    public static class ArrayIter_short implements Iterator<Long> {
        private final short[] array;
        private int i;
        ArrayIter_short(short[] array, int i) { this.array = array; this.i = i; }
        @Override public boolean hasNext() { return array != null && i < array.length; }
        @Override public Long next() {
            if (array != null && i < array.length) return Long.valueOf(array[i++]);
            throw new NoSuchElementException();
        }
        @Override public void remove() { throw new UnsupportedOperationException("remove() not supported"); }
    }

    public static class ArrayIter_boolean implements Iterator<Boolean> {
        private final boolean[] array;
        private int i;
        ArrayIter_boolean(boolean[] array, int i) { this.array = array; this.i = i; }
        @Override public boolean hasNext() { return array != null && i < array.length; }
        @Override public Boolean next() {
            if (array != null && i < array.length) return array[i++];
            throw new NoSuchElementException();
        }
        @Override public void remove() { throw new UnsupportedOperationException("remove() not supported"); }
    }
}
