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
package de.grobmeier.jjson.internal.codegen;

/** Both HTTP adapters use the same byte limit and leave the input stream open. */
final class RequestBodySource {
    private RequestBodySource() {}

    static String methods(String parameters, String invalid, String tooLarge) {
        return """
                    private static byte[] readBody(%1$s) throws IOException {
                        var lengths = headers.get(HttpHeaders.CONTENT_LENGTH);
                        if (lengths == null || headers.get("Transfer-Encoding") != null
                                || headers.get(HttpHeaders.CONTENT_ENCODING) != null) {
                            byte[] body = stream.readNBytes(MAX_BYTES + 1);
                            if (body.length > MAX_BYTES) throw %3$s;
                            return body;
                        }

                        long length = lengths.size() == 1 ? contentLength(lengths.get(0)) : -1;
                        if (length < 0) throw %2$s;
                        if (length > MAX_BYTES) throw %3$s;
                        int size = (int) length;
                        byte[] body = new byte[size];
                        int offset = 0;
                        while (offset < size) {
                            int count = stream.read(body, offset, size - offset);
                            if (count <= 0) throw %2$s;
                            offset += count;
                        }
                        if (stream.read() != -1) {
                            if (size == MAX_BYTES) throw %3$s;
                            throw %2$s;
                        }
                        return body;
                    }

                    // Return -1 for an invalid length. Stop accumulating before the value can overflow.
                    private static long contentLength(String value) {
                        if (value == null || value.isEmpty()) return -1;
                        long size = 0;
                        for (int i = 0; i < value.length(); i++) {
                            int digit = value.charAt(i) - '0';
                            if (digit < 0 || digit > 9) return -1;
                            if (size <= MAX_BYTES) size = size * 10 + digit;
                        }
                        return size;
                    }
                """.formatted(parameters, invalid, tooLarge);
    }
}
