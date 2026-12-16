package org.fresnel.backend.measurement.session;

import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.CRC32;
import static org.junit.jupiter.api.Assertions.*;

class UprightImageTest {
    @Test void acceptsUprightJpegAndRejectsExifOnlyRotationInBothByteOrders() throws Exception {
        for (var order : new ByteOrder[]{ByteOrder.LITTLE_ENDIAN,ByteOrder.BIG_ENDIAN}) {
            assertDoesNotThrow(() -> UprightImage.requireUpright(jpeg(tiff(order,1))));
            for (int orientation = 2; orientation <= 8; orientation++) {
                byte[] source = jpeg(tiff(order,orientation));
                var error = assertThrows(ResponseStatusException.class, () -> UprightImage.requireUpright(source));
                assertTrue(error.getReason().contains("upright pixel orientation"));
            }
        }
    }

    @Test void rejectsPngOrientationAndTruncatedExifDirectory() throws Exception {
        var bytes = new ByteArrayOutputStream();
        bytes.write(new byte[]{(byte)137,80,78,71,13,10,26,10});
        byte[] tag = tiff(ByteOrder.LITTLE_ENDIAN,6);
        bytes.write(ByteBuffer.allocate(4).putInt(tag.length).array());
        byte[] type = new byte[]{101,88,73,102};
        bytes.write(type); bytes.write(tag);
        var checksum = new CRC32(); checksum.update(type); checksum.update(tag);
        bytes.write(ByteBuffer.allocate(4).putInt((int)checksum.getValue()).array());
        assertThrows(ResponseStatusException.class, () -> UprightImage.requireUpright(bytes.toByteArray()));
        byte[] truncated = java.util.Arrays.copyOf(tiff(ByteOrder.LITTLE_ENDIAN,1),12);
        assertThrows(ResponseStatusException.class, () -> UprightImage.requireUpright(jpeg(truncated)));
        assertDoesNotThrow(() -> UprightImage.requireUpright(new byte[0]));
    }

    private static byte[] tiff(ByteOrder order, int orientation) {
        return ByteBuffer.allocate(26).order(order).put((byte)(order == ByteOrder.LITTLE_ENDIAN ? 'I':'M'))
                .put((byte)(order == ByteOrder.LITTLE_ENDIAN ? 'I':'M')).putShort((short)42).putInt(8)
                .putShort((short)1).putShort((short)0x112).putShort((short)3).putInt(1)
                .putShort((short)orientation).putShort((short)0).putInt(0).array();
    }
    private static byte[] jpeg(byte[] tiff) throws Exception {
        var out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte)255,(byte)216,(byte)255,(byte)225});
        out.write(ByteBuffer.allocate(2).putShort((short)(tiff.length+8)).array());
        out.write(new byte[]{69,120,105,102,0,0}); out.write(tiff);
        out.write(new byte[]{(byte)255,(byte)217});
        return out.toByteArray();
    }
}
