/*
 *  Copyright 2026 Christian Grobmeier
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed
 *  on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
 *  either express or implied. See the License for the specific
 *  language governing permissions and limitations under the License.
 */
package benchmark;

import benchmark.generated.ProductArrayReader;
import benchmark.generated.ProductArrayReader.Product;
import de.grobmeier.jjson.stream.JsonReadException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.SequenceInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/** Read over 2 GiB with a small heap. Run separately from the JMH measurements. */
public final class LargeArrayCheck {
    private static final byte[] BLOCK = ("{\"id\":1,\"name\":\"sample\",\"price\":1.20,\"padding\":\""
            + "x".repeat(65536) + "\"},").getBytes(StandardCharsets.UTF_8);
    private static final int COUNT = 32768;
    private static final long PREFIX = 1L + (long) COUNT * BLOCK.length;
    private static final Product EXPECTED = new Product(1L, "sample", new BigDecimal("1.20"));

    private LargeArrayCheck() {}

    private static final class Blocks extends InputStream {
        private int index;
        private int emitted;

        @Override
        public int read(byte[] b, int off, int len) {
            if (emitted == COUNT) {
                return -1;
            }
            int size = Math.min(BLOCK.length - index, len);
            System.arraycopy(BLOCK, index, b, off, size);
            index += size;
            if (index == BLOCK.length) {
                emitted++;
                index = 0;
            }
            return size;
        }

        @Override
        public int read() {
            byte[] one = new byte[1];
            return read(one, 0, 1) == -1 ? -1 : one[0] & 255;
        }
    }

    private static final class Sink implements Consumer<Product> {
        final Blocks blocks = new Blocks();
        int count;
        long first;

        @Override
        public void accept(Product value) {
            if (!EXPECTED.equals(value)) {
                throw new AssertionError("Unexpected product at " + count);
            }
            if (count++ == 0) {
                first = System.nanoTime();
                if (blocks.emitted == COUNT) {
                    throw new AssertionError("Read entire input before first callback");
                }
            }
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1 || !java.util.Set.of("jjson", "jackson", "late-error", "session", "session-late-error")
                .contains(args[0])) {
            throw new IllegalArgumentException("Select jjson, jackson, late-error, session or session-late-error");
        }
        boolean late = args[0].endsWith("late-error");
        var session = args[0].startsWith("session") ? ProductArrayReader.newSession() : null;
        String tail = late ? "false]" : "{\"id\":1,\"name\":\"sample\",\"price\":1.20}]";
        var sink = new Sink();
        var input = new SequenceInputStream(new ByteArrayInputStream(new byte[] {'['}),
                new SequenceInputStream(sink.blocks, new ByteArrayInputStream(tail.getBytes(StandardCharsets.UTF_8))));
        long start = System.nanoTime();
        try (input) {
            if ("jackson".equals(args[0])) {
                ProductArrays.jacksonStream(input, sink);
            } else if (session != null) {
                session.forEach(input, sink);
            } else {
                ProductArrayReader.forEach(input, sink);
            }
            if (late || sink.count != COUNT + 1) {
                throw new AssertionError("Unexpected completion after " + sink.count + " items");
            }
        } catch (JsonReadException error) {
            if (!late || sink.count != COUNT || error.getCode() != JsonReadException.Code.TYPE
                    || !("/" + COUNT).equals(error.getPointer()) || error.getByteOffsetLong() != PREFIX
                    || error.getColumnLong() != PREFIX + 1 || error.getLineLong() != 1) {
                throw error;
            }
            checkOverflow(error::getByteOffset);
            checkOverflow(error::getColumn);
            System.out.printf("Verified %s at %s, byte %d%n", error.getCode(), error.getPointer(), PREFIX);
        }
        long end = System.nanoTime();
        if (session != null) {
            try {
                session.forEach(new ByteArrayInputStream("[false]".getBytes(StandardCharsets.UTF_8)), sink);
                throw new AssertionError("Expected a type error");
            } catch (JsonReadException error) {
                if (error.getCode() != JsonReadException.Code.TYPE || error.getByteOffsetLong() != 1
                        || !"/0".equals(error.getPointer()) || error.getColumnLong() != 2 || error.getLineLong() != 1) {
                    throw error;
                }
            }
        }
        System.out.printf("%s delivered %,d items, first %.3f ms, elapsed %.3f s, input %,d bytes%n",
                args[0], sink.count, (sink.first - start) / 1e6, (end - start) / 1e9, PREFIX + tail.length());
    }

    private static void checkOverflow(Runnable getter) {
        try {
            getter.run();
            throw new AssertionError("Expected integer overflow");
        } catch (ArithmeticException expected) {
            // Call the long accessor for this coordinate.
        }
    }
}
