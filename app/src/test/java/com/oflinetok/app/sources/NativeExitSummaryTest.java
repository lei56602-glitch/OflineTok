package com.oflinetok.app.sources;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.assertEquals;

public class NativeExitSummaryTest {
    private static byte[] join(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.write(part, 0, part.length);
        return out.toByteArray();
    }

    private static byte[] num(int n) {
        if (n < 128) return new byte[]{(byte)n};
        return join(new byte[]{(byte)(n | 128)}, num(n >>> 7));
    }

    private static byte[] value(int key, int n) {
        return join(num(key << 3), num(n));
    }

    private static byte[] message(int key, byte[]... parts) {
        byte[] body = join(parts);
        return join(num((key << 3) | 2), num(body.length), body);
    }

    private static byte[] text(int key, String s) {
        return message(key, s.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] thread(int tid, String filename) {
        byte[] frame = message(4, text(4, "private-symbol"), text(6, filename));
        return message(16, value(1, tid), message(2, value(1, tid), frame, frame));
    }

    private static String parse(byte[] b) {
        return NativeExitSummary.read(new ByteArrayInputStream(b), 12345);
    }

    @Test public void onlyFaultingThreadAndSafeSignalFields() {
        byte[] b = join(value(5, 12345), value(6, 999), text(14, "private-abort"),
                message(10, text(2, "SIGSEGV"), text(4, "SEGV_MAPERR")),
                thread(500, "/data/other.so"), thread(999, "/private/dir/libdemo.so"));
        assertEquals("SIGSEGV SEGV_MAPERR\n崩溃线程涉及 libdemo.so", parse(b));
        assertEquals("", NativeExitSummary.read(new ByteArrayInputStream(b), 2));
    }

    @Test public void noFreeFormTextOrIdentifiers() {
        assertEquals("", parse(join(value(5, 12345), value(6, 120),
                message(10, text(2, "secret"), text(4, "https://example.test")),
                thread(120, "invalid name.so"))));
    }

    @Test public void missingMalformedOrLargeDataDoesNotBreakHistory() {
        assertEquals("", NativeExitSummary.read(null, 1));
        assertEquals("", parse(new byte[]{0x28, (byte)0x80}));
        assertEquals("", parse(join(value(5, 12345), new byte[]{82, 43, 1})));
        assertEquals("", parse(new byte[2 * 1024 * 1024 + 1]));
    }
}
