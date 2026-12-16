package org.fresnel.backend.measurement.session;

import static org.fresnel.backend.measurement.session.MeasurementSessions.bad;

/** Read only the bounded TIFF orientation tag; never silently change the camera coordinate frame. */
final class UprightImage {
    private UprightImage() {}

    static void requireUpright(byte[] bytes) {
        if (bytes.length > 4 && unsigned(bytes[0]) == 255 && unsigned(bytes[1]) == 216) {
            for (int position = 2; position + 4 <= bytes.length;) {
                if (unsigned(bytes[position++]) != 255) return;
                while (position < bytes.length && unsigned(bytes[position]) == 255) position++;
                if (position >= bytes.length) return;
                int marker = unsigned(bytes[position++]);
                if (marker == 218 || marker == 217) return;
                if (marker == 1 || marker >= 208 && marker <= 215) continue;
                if (position + 2 > bytes.length) return;
                int length = (unsigned(bytes[position]) << 8) | unsigned(bytes[position+1]);
                if (length < 2 || length > bytes.length-position) return;
                if (marker == 225 && length >= 8 && matches(bytes,position+2,"Exif\0\0"))
                    tiff(bytes,position+8,position+length);
                position += length;
            }
        } else if (bytes.length >= 8 && unsigned(bytes[0]) == 137 && matches(bytes,1,"PNG\r\n\032\n")) {
            for (int position = 8; position + 12 <= bytes.length;) {
                long length = integer(bytes,position,false);
                if (length > bytes.length-position-12L) return;
                if (matches(bytes,position+4,"eXIf")) tiff(bytes,position+8,position+8+(int) length);
                if (matches(bytes,position+4,"IEND")) return;
                position += 12+(int) length;
            }
        }
    }

    private static void tiff(byte[] bytes, int start, int end) {
        if (end-start < 8) throw bad("Invalid EXIF orientation metadata");
        boolean little = matches(bytes,start,"II");
        if (!little && !matches(bytes,start,"MM") || shortInteger(bytes,start+2,little) != 42)
            throw bad("Invalid EXIF orientation metadata");
        long offset = integer(bytes,start+4,little);
        if (offset < 8 || offset > end-start-2L) throw bad("Invalid EXIF orientation directory");
        int directory = start+(int) offset, count = shortInteger(bytes,directory,little);
        if ((long) directory+2+12L*count > end) throw bad("Truncated EXIF orientation directory");
        for (int index = 0; index < count; index++) {
            int entry = directory+2+12*index;
            if (shortInteger(bytes,entry,little) != 0x112) continue;
            if (shortInteger(bytes,entry+2,little) != 3 || integer(bytes,entry+4,little) != 1)
                throw bad("Invalid EXIF orientation tag");
            int orientation = shortInteger(bytes,entry+8,little);
            if (orientation != 1) throw bad("Rotate or mirror all six images into the same upright pixel orientation and export them before upload; EXIF-only rotation is not accepted");
        }
    }

    private static boolean matches(byte[] bytes, int start, String expected) {
        if (start < 0 || start+expected.length() > bytes.length) return false;
        for (int i = 0; i < expected.length(); i++) if (unsigned(bytes[start+i]) != expected.charAt(i)) return false;
        return true;
    }
    private static int shortInteger(byte[] bytes, int offset, boolean little) {
        return little ? unsigned(bytes[offset]) | unsigned(bytes[offset+1]) << 8
                : unsigned(bytes[offset]) << 8 | unsigned(bytes[offset+1]);
    }
    private static long integer(byte[] bytes, int offset, boolean little) {
        long result = 0;
        for (int i = 0; i < 4; i++) result = result << 8 | unsigned(bytes[offset+(little ? 3-i : i)]);
        return result;
    }
    private static int unsigned(byte value) { return value & 255; }
}
