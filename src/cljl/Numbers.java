package cljl;

import clojure.lang.BigInt;
import cljl.lang.Ratio;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;

/**
 * High-speed numeric tower for Clojol supporting Long, Double, BigInt, BigInteger,
 * BigDecimal, and Ratio with fast-paths for 64-bit Long and Double.
 */
public final class Numbers {

    private Numbers() {}

    public static boolean isNumber(Object o) {
        return o instanceof Number;
    }

    /** Fixed-precision integers only (Long/Integer/Short/Byte) — matches Clojure's int?. */
    public static boolean isInt(Object o) {
        return o instanceof Long || o instanceof Integer || o instanceof Short || o instanceof Byte;
    }

    /** All integers including BigInt and BigInteger — matches Clojure's integer?. */
    public static boolean isInteger(Object o) {
        return o instanceof Long || o instanceof Integer || o instanceof BigInt || o instanceof BigInteger
                || o instanceof Short || o instanceof Byte;
    }

    public static long toLong(Object o) {
        if (o instanceof Long l) return l;
        if (o instanceof Number n) return n.longValue();
        throw new ClassCastException("Cannot cast " + (o == null ? "nil" : o.getClass().getName()) + " to Number");
    }

    public static long longCast(double x) {
        if (x < (double) Long.MIN_VALUE || x > (double) Long.MAX_VALUE) {
            throw new IllegalArgumentException("Value out of range for long: " + x);
        }
        return (long) x;
    }

    public static long longCast(long x) {
        return x;
    }

    public static long longCast(Object o) {
        if (o instanceof Long l) return l.longValue();
        return longCastSlow(o);
    }

    private static long longCastSlow(Object o) {
        if (o instanceof Integer || o instanceof Short || o instanceof Byte) return ((Number) o).longValue();
        if (o instanceof Character c) return (long) c;
        if (o instanceof Double d) return longCast(d.doubleValue());
        if (o instanceof Float f) return longCast((double) f.floatValue());
        if (o instanceof BigInt bi) {
            if (bi.bipart == null) return bi.lpart;
            if (bi.bipart.bitLength() <= 63) return bi.bipart.longValue();
            throw new IllegalArgumentException("Value out of range for long: " + o);
        }
        if (o instanceof BigInteger bi) {
            if (bi.bitLength() <= 63) return bi.longValue();
            throw new IllegalArgumentException("Value out of range for long: " + o);
        }
        if (o instanceof BigDecimal bd) {
            try {
                return bd.toBigInteger().longValueExact();
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("Value out of range for long: " + o);
            }
        }
        if (o instanceof Ratio r) {
            BigInteger q = r.numerator.divide(r.denominator);
            if (q.bitLength() <= 63) return q.longValue();
            throw new IllegalArgumentException("Value out of range for long: " + o);
        }
        return toLong(o);
    }

    public static int intCast(long l) {
        if (l < Integer.MIN_VALUE || l > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Value out of range for int: " + l);
        }
        return (int) l;
    }

    public static int intCast(Object o) {
        long l = longCast(o);
        if (l < Integer.MIN_VALUE || l > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Value out of range for int: " + o);
        }
        return (int) l;
    }

    public static short shortCast(long l) {
        if (l < Short.MIN_VALUE || l > Short.MAX_VALUE) {
            throw new IllegalArgumentException("Value out of range for short: " + l);
        }
        return (short) l;
    }

    public static short shortCast(Object o) {
        long l = longCast(o);
        if (l < Short.MIN_VALUE || l > Short.MAX_VALUE) {
            throw new IllegalArgumentException("Value out of range for short: " + o);
        }
        return (short) l;
    }

    public static byte byteCast(long l) {
        if (l < Byte.MIN_VALUE || l > Byte.MAX_VALUE) {
            throw new IllegalArgumentException("Value out of range for byte: " + l);
        }
        return (byte) l;
    }

    public static byte byteCast(Object o) {
        long l = longCast(o);
        if (l < Byte.MIN_VALUE || l > Byte.MAX_VALUE) {
            throw new IllegalArgumentException("Value out of range for byte: " + o);
        }
        return (byte) l;
    }

    public static char charCast(long l) {
        if (l < Character.MIN_VALUE || l > Character.MAX_VALUE) {
            throw new IllegalArgumentException("Value out of range for char: " + l);
        }
        return (char) l;
    }

    public static char charCast(Object o) {
        if (o instanceof Character c) return c;
        long l = longCast(o);
        if (l < Character.MIN_VALUE || l > Character.MAX_VALUE) {
            throw new IllegalArgumentException("Value out of range for char: " + o);
        }
        return (char) l;
    }

    public static long uncheckedLong(Object o) {
        if (o instanceof Long l) return l;
        if (o instanceof Character c) return (long) c;
        return toLong(o);
    }

    public static int uncheckedInt(Object o) {
        if (o instanceof Double d) return (int) d.doubleValue();
        if (o instanceof Float f) return (int) f.floatValue();
        return (int) uncheckedLong(o);
    }

    public static short uncheckedShort(Object o) {
        return (short) uncheckedLong(o);
    }

    public static byte uncheckedByte(Object o) {
        return (byte) uncheckedLong(o);
    }

    public static char uncheckedChar(Object o) {
        if (o instanceof Character c) return c;
        return (char) uncheckedLong(o);
    }

    public static float uncheckedFloat(Object o) {
        if (o instanceof Float f) return f;
        return (float) toDouble(o);
    }

    public static double uncheckedDouble(Object o) {
        return toDouble(o);
    }

    public static double toDouble(Object o) {
        if (o instanceof Double d) return d;
        if (o instanceof Number n) return n.doubleValue();
        throw new ClassCastException("Cannot cast " + (o == null ? "nil" : o.getClass().getName()) + " to Number");
    }

    public static BigInt toBigInt(Object o) {
        if (o instanceof BigInt bi) return bi;
        if (o instanceof BigInteger bi) return BigInt.fromBigInteger(bi);
        if (o instanceof BigDecimal bd) return BigInt.fromBigInteger(bd.toBigInteger());
        if (o instanceof Ratio r) return BigInt.fromBigInteger(r.numerator.divide(r.denominator));
        if (o instanceof Double || o instanceof Float) {
            return BigInt.fromBigInteger(BigDecimal.valueOf(((Number) o).doubleValue()).toBigInteger());
        }
        if (o instanceof Number n) return BigInt.fromLong(n.longValue());
        if (o instanceof String s) return BigInt.fromBigInteger(new BigInteger(s));
        throw new ClassCastException("Cannot convert to BigInt: " + o);
    }

    public static BigInteger toBigInteger(Object o) {
        if (o instanceof BigInteger bi) return bi;
        if (o instanceof BigInt bi) return bi.toBigInteger();
        if (o instanceof BigDecimal bd) return bd.toBigInteger();
        if (o instanceof Ratio r) return r.numerator.divide(r.denominator);
        if (o instanceof Double || o instanceof Float) {
            return BigDecimal.valueOf(((Number) o).doubleValue()).toBigInteger();
        }
        if (o instanceof Number n) return BigInteger.valueOf(n.longValue());
        if (o instanceof String s) return new BigInteger(s);
        throw new ClassCastException("Cannot convert to BigInteger: " + o);
    }

    private static MathContext currentMathContext() {
        Object mc = RT.MATH_CONTEXT.get();
        return mc instanceof MathContext m ? m : null;
    }

    public static BigDecimal toBigDecimal(Object o) {
        if (o instanceof BigDecimal bd) return bd;
        if (o instanceof BigInt bi) return bi.bipart == null ? BigDecimal.valueOf(bi.lpart) : new BigDecimal(bi.bipart);
        if (o instanceof BigInteger bi) return new BigDecimal(bi);
        if (o instanceof Ratio r) {
            MathContext mc = currentMathContext();
            return r.toBigDecimal(mc != null ? mc : MathContext.DECIMAL128);
        }
        if (o instanceof Double || o instanceof Float) return BigDecimal.valueOf(((Number) o).doubleValue());
        if (o instanceof Number n) return BigDecimal.valueOf(n.longValue());
        if (o instanceof String s) return new BigDecimal(s);
        throw new ClassCastException("Cannot convert to BigDecimal: " + o);
    }

    public static Number reduceBigInt(BigInteger bi) {
        if (bi.bitLength() <= 63) {
            return bi.longValue();
        }
        return BigInt.fromBigInteger(bi);
    }

    public static Number add(Object x, Object y) {
        if (x instanceof Long lx && y instanceof Long ly) {
            return Math.addExact(lx, ly);
        }
        return addSlow(x, y);
    }

    public static Number add(Object x, long y) {
        if (x instanceof Long lx) {
            return Math.addExact(lx, y);
        }
        return addSlow(x, Long.valueOf(y));
    }

    public static Number add(long x, Object y) {
        if (y instanceof Long ly) {
            return Math.addExact(x, ly);
        }
        return addSlow(Long.valueOf(x), y);
    }

    private static Number addSlow(Object x, Object y) {
        if (x instanceof Double || y instanceof Double || x instanceof Float || y instanceof Float) {
            return toDouble(x) + toDouble(y);
        }
        if (x instanceof BigDecimal || y instanceof BigDecimal) {
            MathContext mc = currentMathContext();
            return mc != null ? toBigDecimal(x).add(toBigDecimal(y), mc) : toBigDecimal(x).add(toBigDecimal(y));
        }
        if (x instanceof Ratio || y instanceof Ratio) {
            Ratio rx = toRatio(x);
            Ratio ry = toRatio(y);
            return Ratio.create(
                    rx.numerator.multiply(ry.denominator).add(ry.numerator.multiply(rx.denominator)),
                    rx.denominator.multiply(ry.denominator));
        }
        if (x instanceof BigInt || y instanceof BigInt || x instanceof BigInteger || y instanceof BigInteger) {
            return BigInt.fromBigInteger(toBigInteger(x).add(toBigInteger(y)));
        }
        return Math.addExact(toLong(x), toLong(y));
    }

    private static boolean isSmallInt(Object x) {
        return x instanceof Long || x instanceof Integer || x instanceof Short || x instanceof Byte;
    }

    public static Number num(Object x) {
        if (x instanceof Number n) return n;
        throw new ClassCastException("Cannot cast " + (x == null ? "nil" : x.getClass().getName()) + " to java.lang.Number");
    }

    public static Number addP(Object x, Object y) {
        if (isSmallInt(x) && isSmallInt(y)) {
            long lx = ((Number) x).longValue();
            long ly = ((Number) y).longValue();
            try {
                return Math.addExact(lx, ly);
            } catch (ArithmeticException e) {
                return BigInt.fromBigInteger(BigInteger.valueOf(lx).add(BigInteger.valueOf(ly)));
            }
        }
        return add(x, y);
    }

    public static Number minus(Object x) {
        if (x instanceof Long lx) return Math.negateExact(lx);
        if (x instanceof Double dx) return -dx;
        if (x instanceof Float fx) return -fx;
        if (x instanceof Integer || x instanceof Short || x instanceof Byte) {
            return Math.negateExact(((Number) x).longValue());
        }
        if (x instanceof BigInt bi) return BigInt.fromBigInteger(bi.toBigInteger().negate());
        if (x instanceof BigInteger bi) return BigInt.fromBigInteger(bi.negate());
        if (x instanceof BigDecimal bd) {
            MathContext mc = currentMathContext();
            return mc != null ? bd.negate(mc) : bd.negate();
        }
        if (x instanceof Ratio r) return Ratio.create(r.numerator.negate(), r.denominator);
        return -toDouble(x);
    }

    public static Number minusP(Object x) {
        if (x instanceof Long lx) {
            if (lx == Long.MIN_VALUE) return BigInt.fromBigInteger(BigInteger.valueOf(lx).negate());
            return -lx;
        }
        return minus(x);
    }

    public static Number minus(Object x, Object y) {
        if (x instanceof Long lx && y instanceof Long ly) {
            return Math.subtractExact(lx, ly);
        }
        return minusSlow(x, y);
    }

    public static Number minus(Object x, long y) {
        if (x instanceof Long lx) {
            return Math.subtractExact(lx, y);
        }
        return minusSlow(x, Long.valueOf(y));
    }

    public static Number minus(long x, Object y) {
        if (y instanceof Long ly) {
            return Math.subtractExact(x, ly);
        }
        return minusSlow(Long.valueOf(x), y);
    }

    private static Number minusSlow(Object x, Object y) {
        if (x instanceof Double || y instanceof Double || x instanceof Float || y instanceof Float) {
            return toDouble(x) - toDouble(y);
        }
        if (x instanceof BigDecimal || y instanceof BigDecimal) {
            MathContext mc = currentMathContext();
            return mc != null ? toBigDecimal(x).subtract(toBigDecimal(y), mc) : toBigDecimal(x).subtract(toBigDecimal(y));
        }
        if (x instanceof Ratio || y instanceof Ratio) {
            Ratio rx = toRatio(x);
            Ratio ry = toRatio(y);
            return Ratio.create(
                    rx.numerator.multiply(ry.denominator).subtract(ry.numerator.multiply(rx.denominator)),
                    rx.denominator.multiply(ry.denominator));
        }
        if (x instanceof BigInt || y instanceof BigInt || x instanceof BigInteger || y instanceof BigInteger) {
            return BigInt.fromBigInteger(toBigInteger(x).subtract(toBigInteger(y)));
        }
        return Math.subtractExact(toLong(x), toLong(y));
    }

    public static Number minusP(Object x, Object y) {
        if (isSmallInt(x) && isSmallInt(y)) {
            long lx = ((Number) x).longValue();
            long ly = ((Number) y).longValue();
            try {
                return Math.subtractExact(lx, ly);
            } catch (ArithmeticException e) {
                return BigInt.fromBigInteger(BigInteger.valueOf(lx).subtract(BigInteger.valueOf(ly)));
            }
        }
        return minus(x, y);
    }

    public static Number multiply(Object x, Object y) {
        if (x instanceof Long lx && y instanceof Long ly) {
            return Math.multiplyExact(lx, ly);
        }
        return multiplySlow(x, y);
    }

    public static Number multiply(Object x, long y) {
        if (x instanceof Long lx) {
            return Math.multiplyExact(lx, y);
        }
        return multiplySlow(x, Long.valueOf(y));
    }

    public static Number multiply(long x, Object y) {
        if (y instanceof Long ly) {
            return Math.multiplyExact(x, ly);
        }
        return multiplySlow(Long.valueOf(x), y);
    }

    private static Number multiplySlow(Object x, Object y) {
        if (x instanceof Double || y instanceof Double || x instanceof Float || y instanceof Float) {
            return toDouble(x) * toDouble(y);
        }
        if (x instanceof BigDecimal || y instanceof BigDecimal) {
            MathContext mc = currentMathContext();
            return mc != null ? toBigDecimal(x).multiply(toBigDecimal(y), mc) : toBigDecimal(x).multiply(toBigDecimal(y));
        }
        if (x instanceof Ratio || y instanceof Ratio) {
            Ratio rx = toRatio(x);
            Ratio ry = toRatio(y);
            return Ratio.create(rx.numerator.multiply(ry.numerator), rx.denominator.multiply(ry.denominator));
        }
        if (x instanceof BigInt || y instanceof BigInt || x instanceof BigInteger || y instanceof BigInteger) {
            return BigInt.fromBigInteger(toBigInteger(x).multiply(toBigInteger(y)));
        }
        return Math.multiplyExact(toLong(x), toLong(y));
    }

    public static Number multiplyP(Object x, Object y) {
        if (isSmallInt(x) && isSmallInt(y)) {
            long lx = ((Number) x).longValue();
            long ly = ((Number) y).longValue();
            try {
                return Math.multiplyExact(lx, ly);
            } catch (ArithmeticException e) {
                return BigInt.fromBigInteger(BigInteger.valueOf(lx).multiply(BigInteger.valueOf(ly)));
            }
        }
        return multiply(x, y);
    }

    public static double divideChecked(double x, double y) {
        return x / y;
    }

    public static Number divide(double x, Object y) {
        return x / toDouble(y);
    }

    public static Number divide(Object x, double y) {
        return toDouble(x) / y;
    }

    public static Number divide(Object x, Object y) {
        if (x instanceof Double || y instanceof Double || x instanceof Float || y instanceof Float) {
            return toDouble(x) / toDouble(y);
        }
        if (x instanceof BigDecimal || y instanceof BigDecimal) {
            BigDecimal bdy = toBigDecimal(y);
            if (bdy.compareTo(BigDecimal.ZERO) == 0) throw new ArithmeticException("Divide by zero");
            MathContext mc = currentMathContext();
            if (mc != null) {
                return toBigDecimal(x).divide(bdy, mc);
            }
            return toBigDecimal(x).divide(bdy);
        }
        if (x instanceof Long lx && y instanceof Long ly) {
            if (ly == 0) throw new ArithmeticException("Divide by zero");
            if (lx % ly == 0 && !(lx == Long.MIN_VALUE && ly == -1)) {
                return lx / ly;
            }
            return Ratio.create(lx, ly);
        }
        if (x instanceof Ratio || y instanceof Ratio) {
            Ratio rx = toRatio(x);
            Ratio ry = toRatio(y);
            if (ry.numerator.equals(BigInteger.ZERO)) throw new ArithmeticException("Divide by zero");
            return Ratio.create(rx.numerator.multiply(ry.denominator), rx.denominator.multiply(ry.numerator));
        }
        if (x instanceof BigInt || y instanceof BigInt || x instanceof BigInteger || y instanceof BigInteger) {
            return Ratio.create(toBigInteger(x), toBigInteger(y));
        }
        return Ratio.create(toLong(x), toLong(y));
    }

    public static Number quotient(Object x, Object y) {
        if (x instanceof Long lx && y instanceof Long ly) {
            return lx / ly;
        }
        if (x instanceof Double || y instanceof Double || x instanceof Float || y instanceof Float) {
            double q = toDouble(x) / toDouble(y);
            if (Double.isNaN(q) || Double.isInfinite(q)) return q;
            double tr = q >= 0 ? Math.floor(q) : Math.ceil(q);
            return tr == 0.0 ? 0.0 : tr;
        }
        if (x instanceof BigDecimal || y instanceof BigDecimal) {
            MathContext mc = currentMathContext();
            return mc != null
                    ? toBigDecimal(x).divideToIntegralValue(toBigDecimal(y), mc)
                    : toBigDecimal(x).divideToIntegralValue(toBigDecimal(y));
        }
        if (x instanceof Ratio || y instanceof Ratio) {
            Ratio rx = toRatio(x);
            Ratio ry = toRatio(y);
            if (ry.numerator.signum() == 0) throw new ArithmeticException("Divide by zero");
            BigInteger q = rx.numerator.multiply(ry.denominator).divide(rx.denominator.multiply(ry.numerator));
            return reduceBigInt(q);
        }
        if (x instanceof BigInt || y instanceof BigInt || x instanceof BigInteger || y instanceof BigInteger) {
            BigInteger by = toBigInteger(y);
            if (by.signum() == 0) throw new ArithmeticException("Divide by zero");
            return BigInt.fromBigInteger(toBigInteger(x).divide(by));
        }
        return toLong(x) / toLong(y);
    }

    public static Number remainder(Object x, Object y) {
        if (x instanceof Long lx && y instanceof Long ly) {
            return lx % ly;
        }
        if (x instanceof Double || y instanceof Double || x instanceof Float || y instanceof Float) {
            return toDouble(x) % toDouble(y);
        }
        if (x instanceof BigDecimal || y instanceof BigDecimal) {
            MathContext mc = currentMathContext();
            return mc != null
                    ? toBigDecimal(x).remainder(toBigDecimal(y), mc)
                    : toBigDecimal(x).remainder(toBigDecimal(y));
        }
        if (x instanceof Ratio || y instanceof Ratio) {
            Number q = quotient(x, y);
            return minus(x, multiply(q, y));
        }
        if (x instanceof BigInt || y instanceof BigInt || x instanceof BigInteger || y instanceof BigInteger) {
            return BigInt.fromBigInteger(toBigInteger(x).remainder(toBigInteger(y)));
        }
        return toLong(x) % toLong(y);
    }

    public static Number mod(Object x, Object y) {
        Number rem = remainder(x, y);
        if (isZero(rem)) return rem;
        if (isPos(x) == isPos(y)) return rem;
        return add(rem, y);
    }

    private static ArithmeticException throwOverflow() {
        return new ArithmeticException("long overflow");
    }

    public static long incExact(long x) {
        if (x == Long.MAX_VALUE) throw throwOverflow();
        return x + 1L;
    }

    public static long decExact(long x) {
        if (x == Long.MIN_VALUE) throw throwOverflow();
        return x - 1L;
    }

    public static Number inc(Object x) {
        if (x instanceof Long lx) return incExact(lx);
        return add(x, 1L);
    }

    public static Number incP(Object x) {
        if (x instanceof Long lx) {
            if (lx == Long.MAX_VALUE) return BigInt.fromBigInteger(BigInteger.valueOf(lx).add(BigInteger.ONE));
            return lx + 1L;
        }
        return addP(x, 1L);
    }

    public static Number dec(Object x) {
        if (x instanceof Long lx) return decExact(lx);
        return minus(x, 1L);
    }

    public static Number decP(Object x) {
        if (x instanceof Long lx) {
            if (lx == Long.MIN_VALUE) return BigInt.fromBigInteger(BigInteger.valueOf(lx).subtract(BigInteger.ONE));
            return lx - 1L;
        }
        return minusP(x, 1L);
    }

    public static Number abs(Object x) {
        if (x instanceof Long lx) return Math.abs(lx);
        if (x instanceof Double dx) return Math.abs(dx);
        if (x instanceof Float fx) return Math.abs(fx);
        if (x instanceof Integer ix) return Math.abs((long) ix);
        if (x instanceof Short || x instanceof Byte) return Math.abs(toLong(x));
        if (x instanceof BigInt bi) return BigInt.fromBigInteger(bi.toBigInteger().abs());
        if (x instanceof BigInteger bi) return bi.abs();
        if (x instanceof BigDecimal bd) return bd.abs();
        if (x instanceof Ratio r) return isNeg(r) ? minus(r) : r;
        return Math.abs(toLong(x));
    }

    public static boolean isZero(Object x) {
        if (x instanceof Long lx) return lx == 0L;
        if (x instanceof Double dx) return dx == 0.0;
        if (x instanceof Float fx) return fx == 0.0f;
        if (x instanceof Integer || x instanceof Short || x instanceof Byte) return ((Number) x).longValue() == 0L;
        if (x instanceof BigInt bi) return bi.bipart == null ? bi.lpart == 0L : bi.bipart.signum() == 0;
        if (x instanceof BigInteger bi) return bi.signum() == 0;
        if (x instanceof BigDecimal bd) return bd.signum() == 0;
        if (x instanceof Ratio r) return r.numerator.signum() == 0;
        return toDouble(x) == 0.0;
    }

    public static boolean isPos(Object x) {
        if (x instanceof Long lx) return lx > 0L;
        if (x instanceof Double dx) return dx > 0.0;
        if (x instanceof Float fx) return fx > 0.0f;
        if (x instanceof Integer || x instanceof Short || x instanceof Byte) return ((Number) x).longValue() > 0L;
        if (x instanceof BigInt bi) return bi.bipart == null ? bi.lpart > 0L : bi.bipart.signum() > 0;
        if (x instanceof BigInteger bi) return bi.signum() > 0;
        if (x instanceof BigDecimal bd) return bd.signum() > 0;
        if (x instanceof Ratio r) return r.numerator.signum() > 0;
        return toDouble(x) > 0.0;
    }

    public static boolean isNeg(Object x) {
        if (x instanceof Long lx) return lx < 0L;
        if (x instanceof Double dx) return dx < 0.0;
        if (x instanceof Float fx) return fx < 0.0f;
        if (x instanceof Integer || x instanceof Short || x instanceof Byte) return ((Number) x).longValue() < 0L;
        if (x instanceof BigInt bi) return bi.bipart == null ? bi.lpart < 0L : bi.bipart.signum() < 0;
        if (x instanceof BigInteger bi) return bi.signum() < 0;
        if (x instanceof BigDecimal bd) return bd.signum() < 0;
        if (x instanceof Ratio r) return r.numerator.signum() < 0;
        return toDouble(x) < 0.0;
    }

    public static boolean isEven(Object x) {
        if (x instanceof Long lx) return (lx & 1L) == 0L;
        if (!isInteger(x)) throw new IllegalArgumentException("Argument must be an integer: " + x);
        return (toLong(x) & 1L) == 0L;
    }

    public static boolean isOdd(Object x) {
        if (x instanceof Long lx) return (lx & 1L) != 0L;
        if (!isInteger(x)) throw new IllegalArgumentException("Argument must be an integer: " + x);
        return (toLong(x) & 1L) != 0L;
    }

    public static Number uncheckedAdd(Object a, Object b) {
        if (a instanceof Long la && b instanceof Long lb) return la + lb;
        if (a instanceof Double || b instanceof Double || a instanceof Float || b instanceof Float) {
            return ((Number) a).doubleValue() + ((Number) b).doubleValue();
        }
        return ((Number) a).longValue() + ((Number) b).longValue();
    }

    public static Number uncheckedSubtract(Object a, Object b) {
        if (a instanceof Long la && b instanceof Long lb) return la - lb;
        if (a instanceof Double || b instanceof Double || a instanceof Float || b instanceof Float) {
            return ((Number) a).doubleValue() - ((Number) b).doubleValue();
        }
        return ((Number) a).longValue() - ((Number) b).longValue();
    }

    public static Number uncheckedMultiply(Object a, Object b) {
        if (a instanceof Long la && b instanceof Long lb) return la * lb;
        if (a instanceof Double || b instanceof Double || a instanceof Float || b instanceof Float) {
            return ((Number) a).doubleValue() * ((Number) b).doubleValue();
        }
        return ((Number) a).longValue() * ((Number) b).longValue();
    }

    public static Number uncheckedInc(Object a) {
        if (a instanceof Long la) return la + 1L;
        if (a instanceof Double || a instanceof Float) return ((Number) a).doubleValue() + 1.0;
        return ((Number) a).longValue() + 1L;
    }

    public static Number uncheckedDec(Object a) {
        if (a instanceof Long la) return la - 1L;
        if (a instanceof Double || a instanceof Float) return ((Number) a).doubleValue() - 1.0;
        return ((Number) a).longValue() - 1L;
    }

    public static Number uncheckedNegate(Object a) {
        if (a instanceof Long la) return -la;
        if (a instanceof Double || a instanceof Float) return -((Number) a).doubleValue();
        return -((Number) a).longValue();
    }

    private static boolean isNaN(Object x) {
        return (x instanceof Double dx && Double.isNaN(dx))
                || (x instanceof Float fx && Float.isNaN(fx));
    }

    public static boolean lt(Object x, Object y) {
        if (x instanceof Long lx && y instanceof Long ly) return lx < ly;
        return ltSlow(x, y);
    }

    public static boolean lt(Object x, long y) {
        if (x instanceof Long lx) return lx < y;
        return ltSlow(x, Long.valueOf(y));
    }

    public static boolean lt(long x, Object y) {
        if (y instanceof Long ly) return x < ly;
        return ltSlow(Long.valueOf(x), y);
    }

    private static boolean ltSlow(Object x, Object y) {
        Number nx = num(x);
        Number ny = num(y);
        if (isNaN(nx) || isNaN(ny)) return false;
        return compare(nx, ny) < 0;
    }

    public static boolean lte(Object x, Object y) {
        if (x instanceof Long lx && y instanceof Long ly) return lx <= ly;
        return lteSlow(x, y);
    }

    public static boolean lte(Object x, long y) {
        if (x instanceof Long lx) return lx <= y;
        return lteSlow(x, Long.valueOf(y));
    }

    public static boolean lte(long x, Object y) {
        if (y instanceof Long ly) return x <= ly;
        return lteSlow(Long.valueOf(x), y);
    }

    private static boolean lteSlow(Object x, Object y) {
        Number nx = num(x);
        Number ny = num(y);
        if (isNaN(nx) || isNaN(ny)) return false;
        return compare(nx, ny) <= 0;
    }

    public static boolean gt(Object x, Object y) {
        if (x instanceof Long lx && y instanceof Long ly) return lx > ly;
        return gtSlow(x, y);
    }

    public static boolean gt(Object x, long y) {
        if (x instanceof Long lx) return lx > y;
        return gtSlow(x, Long.valueOf(y));
    }

    public static boolean gt(long x, Object y) {
        if (y instanceof Long ly) return x > ly;
        return gtSlow(Long.valueOf(x), y);
    }

    private static boolean gtSlow(Object x, Object y) {
        Number nx = num(x);
        Number ny = num(y);
        if (isNaN(nx) || isNaN(ny)) return false;
        return compare(nx, ny) > 0;
    }

    public static boolean gte(Object x, Object y) {
        if (x instanceof Long lx && y instanceof Long ly) return lx >= ly;
        return gteSlow(x, y);
    }

    public static boolean gte(Object x, long y) {
        if (x instanceof Long lx) return lx >= y;
        return gteSlow(x, Long.valueOf(y));
    }

    public static boolean gte(long x, Object y) {
        if (y instanceof Long ly) return x >= ly;
        return gteSlow(Long.valueOf(x), y);
    }

    private static boolean gteSlow(Object x, Object y) {
        Number nx = num(x);
        Number ny = num(y);
        if (isNaN(nx) || isNaN(ny)) return false;
        return compare(nx, ny) >= 0;
    }

    public static boolean equal(Object x, Object y) {
        Number nx = num(x);
        Number ny = num(y);
        if (x instanceof Long lx && y instanceof Long ly) return lx.longValue() == ly.longValue();
        if (isNaN(nx) || isNaN(ny)) return false;
        if ((nx instanceof Double || nx instanceof Float) && (ny instanceof Double || ny instanceof Float)) {
            return nx.doubleValue() == ny.doubleValue();
        }
        if ((nx instanceof Double || nx instanceof Float) && ny instanceof Ratio ry) {
            return nx.doubleValue() == ry.doubleValue();
        }
        if (nx instanceof Ratio rx && (ny instanceof Double || ny instanceof Float)) {
            return rx.doubleValue() == ny.doubleValue();
        }
        return compare(nx, ny) == 0;
    }

    public static boolean equal(Object x, long y) {
        if (x instanceof Long lx) return lx == y;
        return equal(x, Long.valueOf(y));
    }

    public static boolean equal(long x, Object y) {
        if (y instanceof Long ly) return x == ly;
        return equal(Long.valueOf(x), y);
    }

    /**
     * Clojure category-aware equivalence (=): integers equal integers of same value,
     * floats equal floats of same value, ratios equal ratios, BigDecimals equal BigDecimals.
     */
    public static boolean equiv(Number x, Number y) {
        if (x instanceof Long lx && y instanceof Long ly) return lx.longValue() == ly.longValue();
        if (isInteger(x) && isInteger(y)) {
            if (x instanceof BigInt || y instanceof BigInt || x instanceof BigInteger || y instanceof BigInteger) {
                return toBigInteger(x).equals(toBigInteger(y));
            }
            return x.longValue() == y.longValue();
        }
        if ((x instanceof Double || x instanceof Float) && (y instanceof Double || y instanceof Float)) {
            return x.doubleValue() == y.doubleValue();
        }
        if (x instanceof BigDecimal bdx && y instanceof BigDecimal bdy) {
            return bdx.compareTo(bdy) == 0;
        }
        if (x instanceof Ratio rx && y instanceof Ratio ry) {
            return rx.equals(ry);
        }
        return false;
    }

    public static float floatCast(double d) {
        if (!Double.isNaN(d) && !Double.isInfinite(d) && (d < -Float.MAX_VALUE || d > Float.MAX_VALUE)) {
            throw new IllegalArgumentException("Value out of range for float: " + d);
        }
        return (float) d;
    }

    public static float floatCast(Object x) {
        if (x instanceof Float f) return f.floatValue();
        double d = ((Number) x).doubleValue();
        if (!Double.isNaN(d) && !Double.isInfinite(d) && (d < -Float.MAX_VALUE || d > Float.MAX_VALUE)) {
            throw new IllegalArgumentException("Value out of range for float: " + x);
        }
        return (float) d;
    }

    private static int compareRatioAndBigDecimal(Ratio r, BigDecimal bd) {
        int scale = bd.scale();
        BigInteger unscaled = bd.unscaledValue();
        if (scale >= 0) {
            BigInteger pow10 = BigInteger.TEN.pow(scale);
            return r.numerator.multiply(pow10).compareTo(unscaled.multiply(r.denominator));
        } else {
            BigInteger pow10 = BigInteger.TEN.pow(-scale);
            return r.numerator.compareTo(unscaled.multiply(pow10).multiply(r.denominator));
        }
    }

    private static int compareDoubleAndExact(double d, Number exact) {
        if (Double.isNaN(d)) return 1;
        if (d == Double.POSITIVE_INFINITY) return 1;
        if (d == Double.NEGATIVE_INFINITY) return -1;
        BigDecimal bd = new BigDecimal(d);
        if (exact instanceof Ratio r) {
            return -compareRatioAndBigDecimal(r, bd);
        }
        return bd.compareTo(toBigDecimalExact(exact));
    }

    private static BigDecimal toBigDecimalExact(Number n) {
        if (n instanceof BigDecimal bd) return bd;
        if (n instanceof BigInt bi) return bi.bipart == null ? BigDecimal.valueOf(bi.lpart) : new BigDecimal(bi.bipart);
        if (n instanceof BigInteger bi) return new BigDecimal(bi);
        if (n instanceof Double || n instanceof Float) return new BigDecimal(n.doubleValue());
        return BigDecimal.valueOf(n.longValue());
    }

    public static int compare(Number x, Number y) {
        if (x instanceof Long lx && y instanceof Long ly) {
            return Long.compare(lx, ly);
        }
        boolean xFloat = x instanceof Double || x instanceof Float;
        boolean yFloat = y instanceof Double || y instanceof Float;
        if (xFloat && yFloat) {
            return Double.compare(x.doubleValue(), y.doubleValue());
        }
        if (xFloat) {
            return compareDoubleAndExact(x.doubleValue(), y);
        }
        if (yFloat) {
            return -compareDoubleAndExact(y.doubleValue(), x);
        }
        if (x instanceof Ratio rx && y instanceof BigDecimal bdy) {
            return compareRatioAndBigDecimal(rx, bdy);
        }
        if (x instanceof BigDecimal bdx && y instanceof Ratio ry) {
            return -compareRatioAndBigDecimal(ry, bdx);
        }
        if (x instanceof BigDecimal || y instanceof BigDecimal) {
            return toBigDecimalExact(x).compareTo(toBigDecimalExact(y));
        }
        if (x instanceof Ratio || y instanceof Ratio) {
            return toRatio(x).compareTo(toRatio(y));
        }
        if (x instanceof BigInt || y instanceof BigInt || x instanceof BigInteger || y instanceof BigInteger) {
            return toBigInteger(x).compareTo(toBigInteger(y));
        }
        return Long.compare(x.longValue(), y.longValue());
    }

    public static Object max(Object x, Object y) {
        if (isNaN(x)) return x;
        if (isNaN(y)) return y;
        return gt(x, y) ? x : y;
    }

    public static Object min(Object x, Object y) {
        if (isNaN(x)) return x;
        if (isNaN(y)) return y;
        return lt(x, y) ? x : y;
    }

    private static Ratio toRatio(Object x) {
        if (x instanceof Ratio r) return r;
        if (x instanceof BigInt bi) return new Ratio(bi.toBigInteger(), BigInteger.ONE);
        if (x instanceof BigInteger bi) return new Ratio(bi, BigInteger.ONE);
        return new Ratio(BigInteger.valueOf(toLong(x)), BigInteger.ONE);
    }

    // Unchecked int arithmetic
    public static int uncheckedAddInt(Object x, Object y) { return uncheckedInt(x) + uncheckedInt(y); }
    public static int uncheckedSubtractInt(Object x, Object y) { return uncheckedInt(x) - uncheckedInt(y); }
    public static int uncheckedMultiplyInt(Object x, Object y) { return uncheckedInt(x) * uncheckedInt(y); }
    public static int uncheckedIncInt(Object x) { return uncheckedInt(x) + 1; }
    public static int uncheckedDecInt(Object x) { return uncheckedInt(x) - 1; }
    public static int uncheckedNegateInt(Object x) { return -uncheckedInt(x); }
    public static int uncheckedDivideInt(Object x, Object y) { return uncheckedInt(x) / uncheckedInt(y); }
    public static int uncheckedRemainderInt(Object x, Object y) { return uncheckedInt(x) % uncheckedInt(y); }

    public static long bitLong(Object x) {
        if (x instanceof Long l) return l.longValue();
        if (x instanceof Integer i) return i.longValue();
        if (x instanceof Short s) return s.longValue();
        if (x instanceof Byte b) return b.longValue();
        throw new IllegalArgumentException("bit operation not supported for: " + (x == null ? "null" : x.getClass()));
    }

    // Bitwise operations
    public static long bitAnd(Object x, Object y) { return bitLong(x) & bitLong(y); }
    public static long bitOr(Object x, Object y) { return bitLong(x) | bitLong(y); }
    public static long bitXor(Object x, Object y) { return bitLong(x) ^ bitLong(y); }
    public static long bitNot(Object x) { return ~bitLong(x); }
    public static long bitAndNot(Object x, Object y) { return bitLong(x) & ~bitLong(y); }
    public static long bitShiftLeft(Object x, Object n) { return bitLong(x) << bitLong(n); }
    public static long bitShiftRight(Object x, Object n) { return bitLong(x) >> bitLong(n); }
    public static long unsignedBitShiftRight(Object x, Object n) { return bitLong(x) >>> bitLong(n); }
    public static boolean bitTest(Object x, Object n) { return (bitLong(x) & (1L << bitLong(n))) != 0; }
    public static long bitSet(Object x, Object n) { return bitLong(x) | (1L << bitLong(n)); }
    public static long bitClear(Object x, Object n) { return bitLong(x) & ~(1L << bitLong(n)); }
    public static long bitFlip(Object x, Object n) { return bitLong(x) ^ (1L << bitLong(n)); }
}
