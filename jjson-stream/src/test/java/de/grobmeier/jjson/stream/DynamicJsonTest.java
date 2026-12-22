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
package de.grobmeier.jjson.stream;

import de.grobmeier.jjson.stream.JsonReadException.Code;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class DynamicJsonTest {
    private static final DynamicJson JSON = DynamicJson.DEFAULT;
    private static final DynamicJson SMALL = new DynamicJson(64, new JsonReadLimits(2, 4, 2), 2, 4);

    private static byte[] utf8(String value) { return value.getBytes(UTF_8); }

    private static void rejects(Runnable call, Code code, String path) {
        var e = assertThrows(JsonReadException.class, call::run);
        assertEquals(code, e.getCode());
        assertEquals(path, e.getPointer());
    }

    @Test public void keepsOrderAndNullsInSpringModel() {
        var model = JSON.readObject(utf8("""
                {"title":"Time report","active":true,"months":[1,null,3],"next":null}
                """));
        assertEquals(List.of("title","active","months","next"),new ArrayList<>(model.keySet()));
        assertEquals(Arrays.asList(1,null,3),model.get("months"));
        assertNull(model.get("next"));
        model.put("active",false);
        assertEquals("{\"title\":\"Time report\",\"active\":false,\"months\":[1,null,3],\"next\":null}",
                JSON.writeString(model));
        assertEquals(model, JSON.read(JSON.write(model)));
        assertNull(JSON.read(JSON.write(null)));
        assertEquals(List.of(), JSON.readArray(utf8(" [] ")));
        rejects(() -> JSON.readArray(utf8("{}")), Code.TYPE, "");
        rejects(() -> JSON.readObject(utf8("null")), Code.TYPE, "");
    }

    @Test public void notificationsUseOnlyStringOrNullValues() {
        Map<String,String> notification = JSON.readStringMap(utf8("{\"text\":\"通知\",\"link\":null}"));
        assertEquals("通知", notification.get("text"));
        assertTrue(notification.containsKey("link"));
        assertEquals(notification, JSON.readStringMap(JSON.write(notification)));
        for (String token : List.of("2","false","[]","{}")) {
            rejects(() -> JSON.readStringMap(utf8("{\"text\":"+token+"}")), Code.TYPE, "/text");
        }
    }

    @Test public void nestedPaymentLocationAndProtocolResponses() {
        for (String json : List.of("""
                {"object":"list","data":[{"id":"sample","amount":7000,"metadata":{}}],"has_more":false}
                ""","""
                {"results":[{"position":{"lat":48.137150,"lon":11.576124},"address":{"countryCode":"DE"}}]}
                ""","""
                {"jsonrpc":"2.0","id":9007199254740993,"result":{"content":[{"type":"text","text":"hello"}]}}
                """)) {
            var value = JSON.readObject(utf8(json));
            assertEquals(json.strip(), JSON.writeString(value));
        }
    }

    @Test public void preciseNumericBoundariesAndScale() {
        var numbers = JSON.readArray(utf8("""
                [-2147483648,2147483647,2147483648,-2147483649,9223372036854775807,-9223372036854775808,
                 9223372036854775808,-9223372036854775809,2.0,2e0,1.2345678901234567890123456789,1e+300]
                """));
        assertEquals(List.of(Integer.MIN_VALUE, Integer.MAX_VALUE, 2147483648L,-2147483649L,Long.MAX_VALUE,
                Long.MIN_VALUE,new BigInteger("9223372036854775808"),new BigInteger("-9223372036854775809"),
                new BigDecimal("2.0"),new BigDecimal("2e0"),new BigDecimal("1.2345678901234567890123456789"),
                new BigDecimal("1e+300")), numbers);
        assertEquals(numbers, JSON.read(JSON.write(numbers)));
        assertEquals("[1,2,1.5,2.25]",JSON.writeString(List.of((byte)1,(short)2,1.5F,2.25D)));
        rejects(() -> JSON.read(utf8("1e2147483648")), Code.DECIMAL_RANGE,"");
    }

    @Test public void fastAndGeneralNumbersMatchJdkValues() {
        var random = new java.util.Random(1330);
        for (int i = 0; i < 5000; i++) {
            var integer = new BigInteger(random.nextInt(180), random);
            if (random.nextBoolean()) integer = integer.negate();
            Object value = JSON.read(utf8(" " + integer + "\n"));
            Class<?> type = integer.bitLength() < 32 ? Integer.class
                    : integer.bitLength() < 64 ? Long.class : BigInteger.class;
            assertEquals(type, value.getClass());
            assertEquals(integer.toString(), value.toString());
            String fraction = integer + "." + random.nextInt(100000000);
            String token = i % 2 == 0 ? fraction : fraction + "e" + (random.nextInt(800) - 400);
            BigDecimal expected = new BigDecimal(token);
            assertEquals(expected, JSON.read(utf8(token)));
            assertEquals(expected, JSON.read(JSON.write(expected)));
        }
        for (String token : List.of("-0.00", "1.2300e+4", "1.2e-8", "12345678901234567.8",
                "-123456789012345678.9", "9.99999999999999999999999999999999999999")) {
            assertEquals(new BigDecimal(token), JSON.read(utf8(token)));
        }
        for (String token : List.of("-0.1", "1e+1", "1234")) {
            SMALL.read(utf8(token));
            rejects(() -> SMALL.read(utf8("[" + token + "0]")), Code.MAX_NUMBER_LENGTH, "/0");
        }
    }

    @Test public void cachedKeysCheckEveryByteAndKeepDecodedDuplicateRules() {
        String prefix = " ".repeat(128);
        String json = "[{\"aaX\":1,\"aaY\":2},{\"aaY\":3,\"aaX\":4},{\"aaY\":5,\"aaZ\":6}]";
        var value = JSON.readArray(utf8(prefix + json));
        assertEquals(json, JSON.writeString(value));
        rejects(() -> JSON.read(utf8(prefix + "{\"aaX\":null,\"aa\\u0058\":1}")), Code.DUPLICATE, "/aaX");
        rejects(() -> JSON.read(utf8(prefix + "{\"aaX\":null,\"aaX\":1}")), Code.DUPLICATE, "/aaX");
        var nested = JSON.read(utf8(prefix + "[{\"aaX\":1},{\"aaX\":2},{\"aaX\":3}]"));
        byte[] bytes = JSON.write(nested);
        var small = new DynamicJson(bytes.length - 1, JsonReadLimits.DEFAULT, 10, 4);
        assertThrows(IllegalArgumentException.class, () -> small.write(nested));
        assertEquals(nested, JSON.read(JSON.pretty().write(nested)));
    }

    @Test public void rejectsDuplicateDecodedKeysEvenWithNullAndPreservesLocation() {
        byte[] source = utf8("[{\"a/b~\":null,\n \"\\u0061/b~\":false}]");
        var e = assertThrows(JsonReadException.class, () -> JSON.read(source));
        assertEquals(Code.DUPLICATE,e.getCode());
        assertEquals("/0/a~1b~0",e.getPointer());
        assertEquals(2,e.getLine());
        assertEquals(2,e.getColumn());
        rejects(() -> JSON.readStringMap(utf8("{\"x\":null,\"x\":\"ok\"}")),Code.DUPLICATE,"/x");
        Map<String,Object> identity = new IdentityHashMap<>();
        identity.put(new String("x"),1);
        identity.put(new String("x"),2);
        assertThrows(IllegalArgumentException.class, () -> JSON.write(identity));
    }

    @Test public void stringsAndKeysEscapeAndRoundTrip() {
        String text = "\0\b\t\n\f\r\"\\</script>&\u2028\u2029é🕐";
        byte[] encoded = JSON.write(Map.of(text,text));
        assertEquals(Map.of(text,text),JSON.read(encoded));
        String json = new String(encoded,UTF_8);
        assertFalse(json.contains("<"));
        assertFalse(json.contains("&"));
        assertTrue(json.chars().noneMatch(i -> i < 32));
        assertEquals("🕐",JSON.read(utf8("\"\\ud83d\\udd50\"")));
        String boundaries = new String(new int[]{0x7f,0x80,0x7ff,0x800,0xd7ff,0xe000,0xffff,0x10000,0x10ffff},0,9);
        assertArrayEquals(utf8("\""+boundaries+"\""),JSON.write(boundaries));
        assertEquals(boundaries,JSON.read(JSON.write(boundaries)));
    }

    @Test public void rejectsMalformedTextAndUnpairedSurrogates() {
        for (String token : List.of("\"\\uD800\"","{\"\\uDC00\":1}","\"\\ud800x\"","\"a\nb\"","\"\\q\"")) {
            assertThrows(JsonReadException.class, () -> JSON.read(utf8(token)));
        }
        for (byte[] bytes : List.of(new byte[]{34,(byte)0x80,34},new byte[]{34,(byte)0xc0,(byte)0xaf,34},
                new byte[]{34,(byte)0xed,(byte)0xa0,(byte)0x80,34},new byte[]{34,(byte)0xe2,(byte)0x82},
                new byte[]{123,34,(byte)0xf5,34,58,49,125})) {
            assertThrows(JsonReadException.class, () -> JSON.read(bytes));
        }
        assertThrows(IllegalArgumentException.class, () -> JSON.write("\ud800"));
        assertThrows(IllegalArgumentException.class, () -> JSON.write(Map.of("\udc00",1)));
    }

    @Test public void nestedListsUseBoundedFrames() {
        String text = "[".repeat(128)+"true"+"]".repeat(128);
        Object deep = JSON.read(utf8(text));
        assertEquals(text,JSON.writeString(deep));
        var error = assertThrows(JsonReadException.class, () -> JSON.read(utf8("["+text+"]")));
        assertEquals(Code.DEPTH,error.getCode());
        assertThrows(IllegalArgumentException.class, () -> JSON.write(List.of(deep)));
        assertEquals("[[1],{}]",SMALL.writeString(SMALL.read(utf8("[[1],{}]"))));
        rejects(() -> SMALL.read(utf8("[[{}]]")),Code.DEPTH,"/0/0");
    }

    @Test public void limitsApplyToBothDirections() {
        String exact="{\"abcd\":[1234,\"😀😀😀😀\"],\"b\":null}";
        assertEquals(exact,SMALL.writeString(SMALL.read(utf8(exact))));
        rejects(() -> SMALL.read(utf8("{\"a\":1,\"b\":2,\"c\":3}")), Code.MAX_PROPERTIES,"/c");
        rejects(() -> SMALL.read(utf8("[1,2,3]")), Code.MAX_ITEMS,"/2");
        rejects(() -> SMALL.read(utf8("[12345]")), Code.MAX_NUMBER_LENGTH,"/0");
        rejects(() -> SMALL.read(utf8("[\"12345\"]")), Code.MAX_LENGTH,"/0");
        assertThrows(JsonReadException.class,()->SMALL.read(utf8("{\"abcde\":0}")));
        for (Object value : List.of(Map.of("a",1,"b",2,"c",3),List.of(1,2,3),"12345",12345,Map.of("abcde",0))) {
            assertThrows(IllegalArgumentException.class, () -> SMALL.write(value));
        }
    }

    @Test public void byteLimitCountsUtf8AndNoPartialValidationOutput() throws IOException {
        var tiny = new DynamicJson(4, JsonReadLimits.DEFAULT, 4, 4);
        assertEquals("é",tiny.read(utf8("\"é\"")));
        assertEquals(4,tiny.write("é").length);
        rejects(() -> tiny.read(utf8("\"é\" ")), Code.MAX_DOCUMENT_BYTES,"");
        var source = new ByteArrayInputStream(utf8("123456789"));
        var error = assertThrows(JsonReadException.class, () -> tiny.read(source));
        assertEquals(Code.MAX_DOCUMENT_BYTES,error.getCode());
        assertEquals(4,source.available());
        var output = new ByteArrayOutputStream();
        assertThrows(IllegalArgumentException.class, () -> tiny.writeTo("éa",output));
        assertEquals(0,output.size());
        tiny.writeTo(true,output);
        assertEquals("true",output.toString(UTF_8));
    }

    @Test public void rejectsCyclesUnsupportedTypesAndCustomNumberText() {
        List<Object> cycle = new ArrayList<>();
        cycle.add(cycle);
        assertThrows(IllegalArgumentException.class, () -> JSON.write(cycle));
        List<Object> shared = List.of(1);
        assertEquals("[[1],[1]]", JSON.writeString(List.of(shared,shared)));
        var custom = new BigInteger("1") { @Override public String toString() { throw new AssertionError(); } };
        for (Object value : List.of(Map.of(1,"a"),new Object(),Double.NaN,Double.POSITIVE_INFINITY,
                Float.NEGATIVE_INFINITY,custom)) {
            assertThrows(IllegalArgumentException.class, () -> JSON.write(value));
        }
    }

    @Test public void requiresExactlyOneValidDocument() {
        for (String text : List.of("","  ","1 2","1.","1e+","-","01","+1","[1,]","[,1]","[1 2]",
                "{\"a\":1,}","{1:2}","{\"a\"1}","nullfalse","[true","{}[]")) {
            assertThrows(text, JsonReadException.class, () -> JSON.read(utf8(text)));
        }
    }
}
