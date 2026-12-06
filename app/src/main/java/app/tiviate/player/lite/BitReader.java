package app.tiviate.player.lite;

/** Reads bits (and Exp-Golomb codes) from a NAL unit whose emulation-prevention bytes were already removed. */
final class BitReader {
    private final byte[] data;
    private final int endBit;
    private int bit;

    BitReader(byte[] data, int offset, int length) {
        this.data = data;
        this.bit = offset * 8;
        this.endBit = (offset + length) * 8;
    }

    int bits(int n) {
        int v = 0;
        for (int i = 0; i < n; i++) {
            if (bit >= endBit) throw new IllegalStateException("end of data");
            v = (v << 1) | ((data[bit >> 3] >> (7 - (bit & 7))) & 1);
            bit++;
        }
        return v;
    }

    boolean flag() { return bits(1) == 1; }

    void skip(int n) {
        bit += n;
        if (bit > endBit) throw new IllegalStateException("end of data");
    }

    int ue() {
        int zeros = 0;
        while (bits(1) == 0) {
            if (++zeros > 31) throw new IllegalStateException("bad exp-golomb");
        }
        return zeros == 0 ? 0 : ((1 << zeros) - 1) + bits(zeros);
    }

    int se() {
        int k = ue();
        return (k & 1) == 1 ? (k + 1) / 2 : -(k / 2);
    }
}
