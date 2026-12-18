/*
 *  Copyright 2007 Christian Grobmeier 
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
package de.grobmeier.jjson.convert;

import de.grobmeier.jjson.JSONArray;
import de.grobmeier.jjson.JSONDepthLimitException;
import de.grobmeier.jjson.JSONNull;
import de.grobmeier.jjson.JSONObject;
import de.grobmeier.jjson.JSONString;

import junit.framework.TestCase;
import org.junit.Assert;
import org.junit.Test;

import de.grobmeier.jjson.JSONValue;
import de.grobmeier.jjson.convert.JSONDecoder;

import java.util.Map;

public class JSONDecoderTest {
    @Test
    public final void testDecodeBoolean() {
        JSONDecoder decoder = 
            new JSONDecoder("[null,true,12]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("[null,true,12]", result.toJSON());
    }
    
    @Test
    public final void testDecodeBoolean2() {
        JSONDecoder decoder = 
            new JSONDecoder("[null,false,12]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("[null,false,12]", result.toJSON());
    }
    
    @Test
    public final void testDecodeBoolean3() {
        JSONDecoder decoder = 
            new JSONDecoder("[null,true,12,false,\"BLA\"]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("[null,true,12,false,\"BLA\"]", result.toJSON());
    }
    
    @Test
    public final void testDecodeNull4() {
        JSONDecoder decoder = 
            new JSONDecoder("[null,12]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("[null,12]", result.toJSON());
    }
    
    @Test
    public final void testDecodeNull() {
        JSONDecoder decoder = 
            new JSONDecoder("[null]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("[null]", result.toJSON());
    }
    
    @Test
    public final void testDecodeNull2() {
        JSONDecoder decoder = 
            new JSONDecoder("null");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("null", result.toJSON());
    }
    
    
    @Test
    public final void testDecodeNull3() {
        JSONDecoder decoder = 
            new JSONDecoder("[null,null]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("[null,null]", result.toJSON());
    }
    
    @Test
    public final void testDecodeSimpleString() {
        JSONDecoder decoder = new JSONDecoder("\"hello\"");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("\"hello\"",result.toJSON());
    }
    
    @Test
    public final void testDecodeString() {
        JSONDecoder decoder = new JSONDecoder("\"hello, its \\\"ME\\\" again!\"");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("\"hello, its \\\"ME\\\" again!\"",result.toJSON());
    }
    
    @Test
    public void preservesDecodedKeysAndJavaText() throws Exception {
        String key = "a\"b\\";
        String value = "4\" display\nC:\\home\\";
        JSONObject object = new JSONObject();
        object.put(key, new JSONString(value));
        String json = "{\"a\\\"b\\\\\":\"4\\\" display\\nC:\\\\home\\\\\"}";
        Assert.assertEquals(json, object.toJSON());
        JSONObject decoded = (JSONObject) new JSONDecoder(json).decode();
        Assert.assertEquals(value, decoded.getValue().get(key).toString());
        Assert.assertEquals(json, decoded.toJSON());
        Assert.assertEquals("é/\t", new JSONDecoder("\"\\u00e9\\/\\t\"").decode().toString());
        Assert.assertEquals(value, new JSONAnnotationDecoder().decode(AnnotatedSetTestClass.class,
                "{\"test1\":" + new JSONAnnotationEncoder().encode(value) + "}").getTest1());
    }

    @Test
    public final void testDecodeObject() {
        JSONDecoder decoder = new JSONDecoder("{\"key\":\"value\"}");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("{\"key\":\"value\"}", result.toJSON());
    }

    @Test
    public final void testDecodeObject2() {
        JSONDecoder decoder = 
            new JSONDecoder("{\"key\":\"value\",\"key2\":\"value2\"}");
        JSONValue result = decoder.decode();
        TestCase.assertEquals(
                "{\"key2\":\"value2\",\"key\":\"value\"}", 
                result.toJSON());
    }
    
    @Test
    public final void testDecodeObject3() {
        JSONDecoder decoder = 
            new JSONDecoder("{\"key\":\"value\",\"key2\":{\"key3\":\"value2\"}}");
        JSONValue result = decoder.decode();
        TestCase.assertEquals(
                "{\"key2\":{\"key3\":\"value2\"},\"key\":\"value\"}", 
                result.toJSON());
    }
    
    @Test
    public final void testDecodeObject4() {
        JSONDecoder decoder = 
            new JSONDecoder("{\"key\":\"value\",\"key2\":{\"key3\":\"value2\"},\"key5\":true}");
        JSONObject result = (JSONObject)decoder.decode();

        Map<String, JSONValue> value = result.getValue();

        Assert.assertEquals("{\"key3\":\"value2\"}", value.get("key2").toJSON());
        Assert.assertEquals("true", value.get("key5").toJSON());
        Assert.assertEquals("\"value\"", value.get("key").toJSON());
    }
    
    @Test
    public final void testDecodeArray() {
        String orig = "[\"key\",\"key2\"]";
        JSONDecoder decoder = new JSONDecoder(orig);
        JSONValue result = decoder.decode();
        TestCase.assertEquals(orig, result.toJSON());
    }
    
    @Test
    public final void testDecodeArrayWithObjects() {
        JSONDecoder decoder = 
            new JSONDecoder("[\"key1\",\"key2\",{\"key3\":\"value3\"}]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals(
                "[\"key1\",\"key2\",{\"key3\":\"value3\"}]", 
                result.toJSON());
    }
    
    @Test
    public void preservesNumericTextAndReadsWhitespace() {
        String numbers = "[12.34567890123456789,1.2300,1e-10,9E+2,-0,9223372036854775808123]";
        Assert.assertEquals(numbers, new JSONDecoder(numbers).decode().toJSON());
        JSONDecoder decoder = new JSONDecoder(" {\n \"price\" :  0.000000000000123456789 \n } ");
        Assert.assertEquals("{\"price\":0.000000000000123456789}", decoder.decode().toJSON());
        Assert.assertEquals("[0.5,-0.5,2,true,null]", new JSONDecoder("[.5, -.5, +2, TRUE, NULL,]").decode().toJSON());
    }

    @Test
    public void reportsInvalidValuesAndTrailingData() {
        for (String input : new String[] {"1e", "1.2.3", "12kg", "true false", "truth", "01", "+-2"}) {
            IllegalArgumentException error = Assert.assertThrows(IllegalArgumentException.class,
                    () -> new JSONDecoder(input).decode());
            Assert.assertTrue(error.getMessage().contains("character"));
        }
    }

    @Test
    public final void testDecodeArrayWithNumber() {
        JSONDecoder decoder = 
            new JSONDecoder("[\"key1\",\"key2\",12345]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("[\"key1\",\"key2\",12345]", result.toJSON());
    }
    
    @Test
    public final void testDecodeArrayWithNumber2() {
        JSONDecoder decoder = 
            new JSONDecoder("[\"key1\",\"key2\",12345.56]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("[\"key1\",\"key2\",12345.56]", result.toJSON());
    }
    
    @Test
    public final void testDecodeArrayWithNumber3() {
        JSONDecoder decoder = 
            new JSONDecoder("[\"key1\",\"key2\",+12345.56]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("[\"key1\",\"key2\",12345.56]", result.toJSON());
    }
    
    @Test
    public final void testDecodeArrayWithNumber4() {
        JSONDecoder decoder = 
            new JSONDecoder("[\"key1\",\"key2\",-12345.56]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("[\"key1\",\"key2\",-12345.56]", result.toJSON());
    }
    
    @Test
    public final void testDecodeArrayWithNumber5() {
        JSONDecoder decoder = 
            new JSONDecoder("[null,12,15]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("[null,12,15]", result.toJSON());
    }
    
    @Test
    public final void testDecodeArrayWithNumber6() {
        JSONDecoder decoder = 
            new JSONDecoder("[\"key1\",\"key2\",-12345.56,\"bla\"]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("[\"key1\",\"key2\",-12345.56,\"bla\"]", result.toJSON());
    }
    
    @Test
    public final void testDecodeArrayWithNumber7() {
        JSONDecoder decoder = 
            new JSONDecoder("[\"key1\",\"key2\",-12345.56,\"bla\",null]");
        JSONValue result = decoder.decode();
        TestCase.assertEquals("[\"key1\",\"key2\",-12345.56,\"bla\",null]", result.toJSON());
    }
    
    @Test
    public final void testEmptyArray() {
    	String json = "{\"total\":0,\"data\":[]}";
    	JSONDecoder decoder = new JSONDecoder(json);
    	JSONValue result = decoder.decode();
    	TestCase.assertEquals(json, result.toJSON());
    }

    @Test
    public final void testEmptySpace() {
    	String json = "{\"total\":123, \"data\":[{\"text\":\"test :-) \"},{\"a.name\":\"hello\"}]}";
    	JSONDecoder decoder = new JSONDecoder(json);
    	JSONValue result = decoder.decode();
    	// Attention: blanks between object members are not supported in plain json - there they are not generated in toJSON
    	TestCase.assertEquals("{\"total\":123,\"data\":[{\"text\":\"test :-) \"},{\"a.name\":\"hello\"}]}", result.toJSON());
    }
    
    @Test 
    public final void testNestedArraySymbols() {
    	String json ="\"test[]test\"";
    	JSONDecoder decoder = new JSONDecoder(json);
    	JSONValue result = decoder.decode();
    	TestCase.assertEquals(json, result.toJSON());
    }
    
    @Test 
    public final void testNestedObjectSymbols() {
    	String json ="\"test{}te{[]}st\"";
    	JSONDecoder decoder = new JSONDecoder(json);
    	JSONValue result = decoder.decode();
    	TestCase.assertEquals(json, result.toJSON());
    }
    
    @Test 
    public final void testSomething() {
    	String json ="{\"roles\":{}}";
    	JSONDecoder decoder = new JSONDecoder(json);
    	JSONValue result = decoder.decode();
    	TestCase.assertEquals(json, result.toJSON());
    }

    @Test
    public void testDefaultNestingLimit() {
        assertNestedArrays(128, new JSONDecoder(nestedArrays(128)).decode());

        JSONDecoder decoder = new JSONDecoder(nestedArrays(129));
        JSONDepthLimitException exception = Assert.assertThrows(JSONDepthLimitException.class, decoder::decode);
        Assert.assertEquals("Maximum JSON nesting depth of 128 exceeded", exception.getMessage());
    }

    @Test
    public void testHigherNestingLimit() {
        assertNestedArrays(129, new JSONDecoder(nestedArrays(129), 129).decode());
    }

    @Test
    public void testCustomNestingLimitCountsEachPath() {
        String belowLimit = "{\"value\":[]}";
        String atLimit = "[{\"value\":[\"[]{}\"]},{\"value\":[]}]";
        Assert.assertEquals(belowLimit, new JSONDecoder(belowLimit, 3).decode().toJSON());
        Assert.assertEquals(atLimit, new JSONDecoder(atLimit, 3).decode().toJSON());
    }

    @Test
    public void testCustomNestingLimitRejectsObjectsAndArrays() {
        JSONDecoder objectDecoder = new JSONDecoder("{\"value\":[{}]}", 2);
        JSONDecoder arrayDecoder = new JSONDecoder("{\"value\":{\"child\":[]}}", 2);
        JSONDepthLimitException objectError = Assert.assertThrows(JSONDepthLimitException.class, objectDecoder::decode);
        JSONDepthLimitException arrayError = Assert.assertThrows(JSONDepthLimitException.class, arrayDecoder::decode);
        Assert.assertEquals("Maximum JSON nesting depth of 2 exceeded", objectError.getMessage());
        Assert.assertEquals(objectError.getMessage(), arrayError.getMessage());
    }

    @Test
    public void testNestingLimitMustBePositive() {
        Assert.assertThrows(IllegalArgumentException.class, () -> new JSONDecoder("null", 0));
        Assert.assertThrows(IllegalArgumentException.class, () -> new JSONDecoder("null", -1));
    }

    private static String nestedArrays(int depth) {
        StringBuilder json = new StringBuilder();
        for (int level = 0; level < depth; level++) {
            json.append('[');
        }
        json.append("null");
        for (int level = 0; level < depth; level++) {
            json.append(']');
        }
        return json.toString();
    }

    private static void assertNestedArrays(int depth, JSONValue value) {
        for (int level = 0; level < depth; level++) {
            JSONArray array = (JSONArray) value;
            Assert.assertEquals(1, array.getValue().size());
            value = array.getValue().get(0);
        }
        Assert.assertTrue(value instanceof JSONNull);
    }
}
