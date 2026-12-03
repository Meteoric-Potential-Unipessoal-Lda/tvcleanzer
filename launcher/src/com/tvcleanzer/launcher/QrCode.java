package com.tvcleanzer.launcher;

/** 2.01: a QR code for the «Защищённое соединение» screen (byte mode, error correction M,
 *  versions 1–10: up to 213 bytes). After Project Nayuki's QR generator (MIT), cut down to what
 *  a link on a TV screen needs. */
final class QrCode {
    private static final int[] ECC_M = {-1, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26};
    private static final int[] BLOCKS_M = {-1, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5};

    private final int size;
    private final boolean[][] mod, fn;

    private QrCode(int ver) {
        size = ver * 4 + 17;
        mod = new boolean[size][size];
        fn = new boolean[size][size];
    }

    /** Dark modules, [y][x]; null when the text is too long. */
    static boolean[][] encode(String text) {
        byte[] data;
        try { data = text.getBytes("UTF-8"); } catch (Exception e) { return null; }
        for (int ver = 1; ver <= 10; ver++) {
            int cap = dataCodewords(ver) * 8;
            int ccBits = ver <= 9 ? 8 : 16;
            if (4 + ccBits + data.length * 8 > cap) continue;
            int[] bits = new int[cap];
            int n = 0;
            n = put(bits, n, 4, 4);
            n = put(bits, n, data.length, ccBits);
            for (byte b : data) n = put(bits, n, b & 0xFF, 8);
            n = put(bits, n, 0, Math.min(4, cap - n));
            n = put(bits, n, 0, (8 - n % 8) % 8);
            byte[] cw = new byte[cap / 8];
            for (int i = 0; i < n; i++) cw[i >>> 3] |= bits[i] << (7 - (i & 7));
            for (int i = n / 8, p = 0; i < cw.length; i++, p ^= 1) cw[i] = (byte) (p == 0 ? 0xEC : 0x11);
            QrCode q = new QrCode(ver);
            q.functions(ver);
            q.place(q.withEcc(ver, cw));
            q.mask(0);
            q.format(0);
            return q.mod;
        }
        return null;
    }

    private static int put(int[] bits, int n, int val, int len) {
        for (int i = len - 1; i >= 0; i--) bits[n++] = (val >>> i) & 1;
        return n;
    }

    private static int rawModules(int ver) {
        int r = (16 * ver + 128) * ver + 64;
        if (ver >= 2) {
            int na = ver / 7 + 2;
            r -= (25 * na - 10) * na - 55;
            if (ver >= 7) r -= 36;
        }
        return r;
    }

    private static int dataCodewords(int ver) {
        return rawModules(ver) / 8 - ECC_M[ver] * BLOCKS_M[ver];
    }

    private void set(int x, int y, boolean dark) {
        mod[y][x] = dark;
        fn[y][x] = true;
    }

    private void functions(int ver) {
        for (int i = 0; i < size; i++) {
            set(6, i, i % 2 == 0);
            set(i, 6, i % 2 == 0);
        }
        finder(3, 3);
        finder(size - 4, 3);
        finder(3, size - 4);
        int[] al = alignment(ver);
        for (int i = 0; i < al.length; i++)
            for (int j = 0; j < al.length; j++) {
                if (i == 0 && j == 0 || i == 0 && j == al.length - 1 || i == al.length - 1 && j == 0) continue;
                for (int dy = -2; dy <= 2; dy++)
                    for (int dx = -2; dx <= 2; dx++)
                        set(al[i] + dx, al[j] + dy, Math.max(Math.abs(dx), Math.abs(dy)) != 1);
            }
        format(0); // reserve
        if (ver >= 7) {
            int rem = ver;
            for (int i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >>> 11) * 0x1F25);
            int bits = ver << 12 | rem;
            for (int i = 0; i < 18; i++) {
                boolean b = ((bits >>> i) & 1) != 0;
                int a = size - 11 + i % 3, c = i / 3;
                set(a, c, b);
                set(c, a, b);
            }
        }
    }

    private void finder(int x, int y) {
        for (int dy = -4; dy <= 4; dy++)
            for (int dx = -4; dx <= 4; dx++) {
                int d = Math.max(Math.abs(dx), Math.abs(dy)), xx = x + dx, yy = y + dy;
                if (xx >= 0 && xx < size && yy >= 0 && yy < size) set(xx, yy, d != 2 && d != 4);
            }
    }

    private int[] alignment(int ver) {
        if (ver == 1) return new int[0];
        int na = ver / 7 + 2;
        int step = (ver * 4 + na * 2 + 1) / (na * 2 - 2) * 2;
        int[] r = new int[na];
        r[0] = 6;
        for (int i = na - 1, pos = size - 7; i >= 1; i--, pos -= step) r[i] = pos;
        return r;
    }

    /** Level M is 0 in the format bits. */
    private void format(int mask) {
        int data = mask; // (0 << 3) | mask
        int rem = data;
        for (int i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
        int bits = (data << 10 | rem) ^ 0x5412;
        for (int i = 0; i <= 5; i++) set(8, i, bit(bits, i));
        set(8, 7, bit(bits, 6));
        set(8, 8, bit(bits, 7));
        set(7, 8, bit(bits, 8));
        for (int i = 9; i < 15; i++) set(14 - i, 8, bit(bits, i));
        for (int i = 0; i < 8; i++) set(size - 1 - i, 8, bit(bits, i));
        for (int i = 8; i < 15; i++) set(8, size - 15 + i, bit(bits, i));
        set(8, size - 8, true);
    }

    private static boolean bit(int x, int i) {
        return ((x >>> i) & 1) != 0;
    }

    private byte[] withEcc(int ver, byte[] data) {
        int nb = BLOCKS_M[ver], ecl = ECC_M[ver];
        int raw = rawModules(ver) / 8;
        int nShort = nb - raw % nb, shortLen = raw / nb;
        byte[] div = divisor(ecl);
        byte[][] blocks = new byte[nb][];
        for (int i = 0, k = 0; i < nb; i++) {
            int len = shortLen - ecl + (i < nShort ? 0 : 1);
            byte[] dat = java.util.Arrays.copyOfRange(data, k, k + len);
            k += len;
            byte[] ecc = remainder(dat, div);
            byte[] b = new byte[shortLen + 1];
            System.arraycopy(dat, 0, b, 0, len);
            System.arraycopy(ecc, 0, b, b.length - ecl, ecl);
            blocks[i] = b;
        }
        byte[] out = new byte[raw];
        int n = 0;
        for (int i = 0; i < blocks[0].length; i++)
            for (int j = 0; j < nb; j++)
                if (i != shortLen - ecl || j >= nShort) out[n++] = blocks[j][i];
        return out;
    }

    private static byte[] divisor(int deg) {
        byte[] r = new byte[deg];
        r[deg - 1] = 1;
        int root = 1;
        for (int i = 0; i < deg; i++) {
            for (int j = 0; j < deg; j++) {
                r[j] = (byte) mul(r[j] & 0xFF, root);
                if (j + 1 < deg) r[j] ^= r[j + 1];
            }
            root = mul(root, 0x02);
        }
        return r;
    }

    private static byte[] remainder(byte[] data, byte[] div) {
        byte[] r = new byte[div.length];
        for (byte b : data) {
            int f = (b ^ r[0]) & 0xFF;
            System.arraycopy(r, 1, r, 0, r.length - 1);
            r[r.length - 1] = 0;
            for (int i = 0; i < r.length; i++) r[i] ^= mul(div[i] & 0xFF, f);
        }
        return r;
    }

    private static int mul(int x, int y) {
        int z = 0;
        for (int i = 7; i >= 0; i--) {
            z = (z << 1) ^ ((z >>> 7) * 0x11D);
            z ^= ((y >>> i) & 1) * x;
        }
        return z & 0xFF;
    }

    private void place(byte[] data) {
        int i = 0;
        for (int right = size - 1; right >= 1; right -= 2) {
            if (right == 6) right = 5;
            for (int v = 0; v < size; v++)
                for (int j = 0; j < 2; j++) {
                    int x = right - j;
                    boolean up = ((right + 1) & 2) == 0;
                    int y = up ? size - 1 - v : v;
                    if (!fn[y][x] && i < data.length * 8) {
                        mod[y][x] = bit(data[i >>> 3], 7 - (i & 7));
                        i++;
                    }
                }
        }
    }

    private void mask(int m) {
        for (int y = 0; y < size; y++)
            for (int x = 0; x < size; x++)
                if (!fn[y][x] && (x + y) % 2 == 0) mod[y][x] = !mod[y][x];
    }
}
