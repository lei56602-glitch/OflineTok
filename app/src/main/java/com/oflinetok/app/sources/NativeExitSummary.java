package com.oflinetok.app.sources;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Small read-only projection of Android's debuggerd/proto/tombstone.proto (API 31+).
 * Bound the input, check the PID and select only the crashing thread. No command lines,
 * memory, log buffers, abort text, function names or full paths are returned.
 */
final class NativeExitSummary {
    private NativeExitSummary() {}

    static String read(InputStream stream, int expectedPid) {
        if (stream == null || expectedPid <= 0) return "";
        try {
            byte[] data = new byte[2 * 1024 * 1024];
            int size = 0;
            while (size < data.length) {
                int n = stream.read(data, size, data.length - size);
                if (n < 0) break;
                if (n == 0) return "";
                size += n;
            }
            if (size == data.length && stream.read() != -1) return "";
            ByteBuffer message = ByteBuffer.wrap(data, 0, size);
            if (integer(message, 5) != expectedPid) return "";
            long tid = integer(message, 6);
            ByteBuffer signal = field(message, 10);
            String name = text(signal, 2);
            String code = text(signal, 4);
            String result = name.matches("SIG[A-Z0-9]{1,16}") ? name : "";
            if (code.matches("(SI|SEGV|BUS|ILL|FPE|TRAP|SYS)_[A-Z0-9_]{1,24}")) {
                result = (result + " " + code).trim();
            }
            Set<String> libraries = new LinkedHashSet<>();
            ByteBuffer threads = message.duplicate();
            ByteBuffer entry;
            while (tid > 0 && (entry = next(threads, 16)) != null) {
                if (integer(entry, 1) != tid) continue;
                ByteBuffer thread = field(entry, 2);
                if (integer(thread, 1) != tid) continue;
                ByteBuffer frame;
                while (libraries.size() < 5 && (frame = next(thread, 4)) != null) {
                    String path = text(frame, 6);
                    String file = path.substring(path.lastIndexOf('/') + 1);
                    if (file.matches("[A-Za-z0-9_+.-]{1,80}\\.so")) libraries.add(file);
                }
                break;
            }
            if (!libraries.isEmpty()) result += "\n崩溃线程涉及 " + String.join(" · ", libraries);
            return result.trim();
        } catch (IOException | RuntimeException ignored) {
            // Some builds omit the trace, truncate it, or supply an unrelated ANR trace.
            return "";
        }
    }

    private static long varint(ByteBuffer b) throws IOException {
        long value = 0;
        for (int shift = 0; shift < 64; shift += 7) {
            int v = b.get() & 255;
            if (shift == 63 && v > 1) throw new IOException();
            value |= (long) (v & 127) << shift;
            if (v < 128) return value;
        }
        throw new IOException();
    }

    private static int tag(ByteBuffer b) throws IOException {
        long v = varint(b);
        if (v < 8 || v > 0xffffffffL) throw new IOException();
        return (int) v;
    }

    private static int length(ByteBuffer b, int wire) throws IOException {
        if (wire == 1) return 8;
        if (wire == 5) return 4;
        if (wire != 2) throw new IOException();
        long size = varint(b);
        if (size < 0 || size > b.remaining()) throw new IOException();
        return (int) size;
    }

    private static long integer(ByteBuffer original, int field) throws IOException {
        if (original == null) return -1;
        ByteBuffer b = original.duplicate();
        while (b.hasRemaining()) {
            int tag = tag(b);
            if ((tag & 7) == 0) {
                long value = varint(b);
                if ((tag >>> 3) == field) return value;
            } else {
                int n = length(b, tag & 7);
                b.position(b.position() + n);
            }
        }
        return -1;
    }

    private static ByteBuffer next(ByteBuffer b, int field) throws IOException {
        while (b.hasRemaining()) {
            int tag = tag(b);
            int wire = tag & 7;
            if (wire == 0) {
                varint(b);
                continue;
            }
            int n = length(b, wire);
            if (wire == 2 && (tag >>> 3) == field) {
                ByteBuffer slice = b.slice();
                slice.limit(n);
                b.position(b.position() + n);
                return slice;
            }
            b.position(b.position() + n);
        }
        return null;
    }

    private static ByteBuffer field(ByteBuffer message, int number) throws IOException {
        return message == null ? null : next(message.duplicate(), number);
    }

    private static String text(ByteBuffer message, int number) throws IOException {
        ByteBuffer bytes = field(message, number);
        if (bytes == null || bytes.remaining() > 1024) return "";
        return StandardCharsets.UTF_8.decode(bytes).toString();
    }
}
