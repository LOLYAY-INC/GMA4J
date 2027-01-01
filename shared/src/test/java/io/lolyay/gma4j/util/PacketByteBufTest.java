package io.lolyay.gma4j.util;

import io.lolyay.gma4j.net.util.PacketByteBuf;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.BitSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

class PacketByteBufTest {

    private enum Sample { A, B }

    private static PacketByteBuf reader(int... bytes) {
        byte[] data = new byte[bytes.length];
        for (int i = 0; i < bytes.length; i++) {
            data[i] = (byte) bytes[i];
        }
        return PacketByteBuf.wrap(data);
    }

    private static PacketByteBuf varInt(int value) {
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writeVarInt(value);
        return PacketByteBuf.wrap(writer.toByteArray());
    }

    @Test
    void toByteArrayReturnsExactContentWithoutSlack() {
        PacketByteBuf writer = PacketByteBuf.allocate();
        for (int i = 0; i < 17; i++) {
            writer.writeByte(i);
        }

        byte[] trimmed = writer.toByteArray();
        assertEquals(17, trimmed.length);
        assertTrueAbove(writer.capacity(), 17);
        for (int i = 0; i < 17; i++) {
            assertEquals(i, trimmed[i] & 0xFF);
        }
    }

    @Test
    void toByteArrayCopiesSoLaterWritesDoNotLeak() {
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writeInt(42);
        byte[] snapshot = writer.toByteArray();
        writer.writeInt(99);

        assertEquals(4, snapshot.length);
        assertEquals(42, PacketByteBuf.readInt(snapshot, 0));
    }

    @Test
    void varIntOverflowThrows() {
        assertThrows(IndexOutOfBoundsException.class, () -> reader(0x80, 0x80, 0x80, 0x80, 0x80, 0x01).readVarInt());
    }

    @Test
    void varIntFifthByteOverflowBitsRejected() {
        assertThrows(IndexOutOfBoundsException.class, () -> reader(0x80, 0x80, 0x80, 0x80, 0x10).readVarInt());
    }

    @Test
    void varLongTenthByteOverflowBitsRejected() {
        assertThrows(IndexOutOfBoundsException.class,
                () -> reader(0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x02).readVarLong());
    }

    @Test
    void varIntFiveByteNegativeRoundTrips() {
        assertEquals(-1, varInt(-1).readVarInt());
        assertEquals(Integer.MIN_VALUE, varInt(Integer.MIN_VALUE).readVarInt());
    }

    @Test
    void varLongOverflowThrows() {
        assertThrows(IndexOutOfBoundsException.class,
                () -> reader(0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x01).readVarLong());
    }

    @Test
    void varLongRoundTrips() {
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writeVarLong(-1L);
        writer.writeVarLong(Long.MIN_VALUE);
        PacketByteBuf back = PacketByteBuf.wrap(writer.toByteArray());
        assertEquals(-1L, back.readVarLong());
        assertEquals(Long.MIN_VALUE, back.readVarLong());
    }

    @Test
    void hugeReadByteArrayFailsWithoutAllocating() {
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            PacketByteBuf tiny = reader(1, 2, 3, 4);
            assertThrows(IndexOutOfBoundsException.class, () -> tiny.readByteArray(Integer.MAX_VALUE));
        });
    }

    @Test
    void negativeReadByteArrayThrows() {
        assertThrows(IndexOutOfBoundsException.class, () -> reader(1, 2).readByteArray(-5));
    }

    @Test
    void negativePrefixedBytesThrows() {
        assertThrows(IndexOutOfBoundsException.class, () -> varInt(-1).readPrefixedBytes(16));
    }

    @Test
    void prefixedBytesBeyondMaxThrows() {
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writePrefixedBytes(new byte[32]);
        assertThrows(IndexOutOfBoundsException.class, () -> PacketByteBuf.wrap(writer.toByteArray()).readPrefixedBytes(16));
    }

    @Test
    void negativeEnumArrayCountThrows() {
        assertThrows(IndexOutOfBoundsException.class, () -> varInt(-1).readPrefixedEnumArray(Sample.class, 8));
    }

    @Test
    void enumArrayOrdinalBeyondConstantsThrows() {
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writePrefixedEnumArray(List.of(Sample.A, Sample.A));
        writer.setByte(1, 7);
        assertThrows(IndexOutOfBoundsException.class,
                () -> PacketByteBuf.wrap(writer.toByteArray()).readPrefixedEnumArray(Sample.class, 8));
    }

    @Test
    void negativePrefixedArrayCountThrows() {
        assertThrows(IndexOutOfBoundsException.class, () -> varInt(-1).readPrefixedArray(buf -> 0));
    }

    @Test
    void prefixedArrayCountBeyondRemainingThrows() {
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writeVarInt(1000);
        writer.writeByte(0);
        PacketByteBuf short_ = PacketByteBuf.wrap(writer.toByteArray());
        assertThrows(IndexOutOfBoundsException.class, () -> short_.readPrefixedArray(PacketByteBuf::readByte));
    }

    @Test
    void prefixedArrayUsesCountOnly() {
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writePrefixedArray(List.of(3, 5, 7), (buf, value) -> buf.writeByte(value));
        assertArrayEquals(new byte[]{3, 3, 5, 7}, writer.toByteArray());
    }

    @Test
    void prefixedArrayRoundTrips() {
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writePrefixedArray(List.of(3, 5, 7), (buf, value) -> buf.writeByte(value));
        PacketByteBuf back = PacketByteBuf.wrap(writer.toByteArray());
        assertEquals(List.of((byte) 3, (byte) 5, (byte) 7), back.readPrefixedArray(PacketByteBuf::readByte));
        assertEquals(0, back.readableBytes());
    }

    @Test
    void enumArrayRoundTrips() {
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writePrefixedEnumArray(List.of(Sample.B, Sample.A));
        PacketByteBuf back = PacketByteBuf.wrap(writer.toByteArray());
        assertEquals(List.of(Sample.B, Sample.A), back.readPrefixedEnumArray(Sample.class, 2));
    }

    @Test
    void stringRoundTrips() {
        String value = "grüße, 😀 and ascii";
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writeString(value);
        assertEquals(value, PacketByteBuf.wrap(writer.toByteArray()).readString());
    }

    @Test
    void oversizedStringRejectedOnWrite() {
        String value = "a".repeat(PacketByteBuf.MAX_STRING_LENGTH + 1);
        assertThrows(IllegalArgumentException.class, () -> PacketByteBuf.allocate().writeString(value));
    }

    @Test
    void stringBeyondMaxRejectedOnRead() {
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writeString("0123456789");
        assertThrows(IndexOutOfBoundsException.class, () -> PacketByteBuf.wrap(writer.toByteArray()).readString(4));
    }

    @Test
    void uuidRoundTrips() {
        UUID uuid = UUID.randomUUID();
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writeUUID(uuid);
        assertEquals(uuid, PacketByteBuf.wrap(writer.toByteArray()).readUUID());
    }

    @Test
    void optionalRoundTrips() {
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writeOptional(Optional.of(42), (buf, value) -> buf.writeInt(value));
        writer.writeOptional(Optional.<Integer>empty(), (buf, value) -> buf.writeInt(value));
        PacketByteBuf back = PacketByteBuf.wrap(writer.toByteArray());
        assertEquals(Optional.of(42), back.readOptional(PacketByteBuf::readInt));
        assertEquals(Optional.<Integer>empty(), back.readOptional(PacketByteBuf::readInt));
    }

    @Test
    void fixedBitSetRoundTrips() {
        BitSet bits = new BitSet();
        bits.set(0);
        bits.set(9);
        PacketByteBuf writer = PacketByteBuf.allocate();
        writer.writeFixedBitSet(bits, 16);
        assertEquals(2, writer.toByteArray().length);
        assertEquals(bits, PacketByteBuf.wrap(writer.toByteArray()).readFixedBitSet(16));
    }

    @Test
    void wrappingACallerBufferDoesNotCopy() {
        byte[] data = {1, 2, 3};
        PacketByteBuf buf = PacketByteBuf.wrap(data);
        assertEquals(1, buf.readByte());
        assertEquals(2, buf.readableBytes());
        assertEquals(1, buf.readerIndex());
    }

    @Test
    void plainByteBufDelegationStaysIntact() {
        PacketByteBuf buf = new PacketByteBuf(Unpooled.buffer());
        buf.writeInt(7);
        buf.writeLong(9L);
        assertEquals(12, buf.writerIndex());
        assertEquals(7, buf.getInt(0));
        assertEquals(9L, buf.getLong(4));
    }

    private static void assertTrueAbove(int actual, int bound) {
        if (actual <= bound) {
            throw new AssertionError("expected " + actual + " > " + bound);
        }
    }
}
