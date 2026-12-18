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

import de.grobmeier.jjson.JSONDepthLimitException;
import de.grobmeier.jjson.JSONException;
import junit.framework.TestCase;

import org.junit.Assert;
import org.junit.Test;

import de.grobmeier.jjson.convert.JSONAnnotationEncoder;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;


public class JSONAnnotationEncoderTest {
    @JSON
    public static class Dated {
        @JSON(dateFormat = "yyyy-MM-dd")
        private final Date created = new Date(946728000000L);

        public Date getCreated() {
            return created;
        }
    }

    @Test
    public void formatsDatesWithAndWithoutAFieldAnnotation() throws Exception {
        Dated item = new Dated();
        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        String day = new SimpleDateFormat("yyyy-MM-dd").format(item.getCreated());
        String timestamp = new SimpleDateFormat("dd.MM.yyyy HH:mm:ss").format(item.getCreated());
        Assert.assertEquals("{\"created\":\"" + day + "\"}", encoder.encode(item));
        Assert.assertEquals("\"" + timestamp + "\"", encoder.encode(item.getCreated()));
        Assert.assertEquals("[\"" + timestamp + "\"]", encoder.encode(Collections.singletonList(item.getCreated())));
    }

    @Test
    public void testSimpleClass() throws Exception {
    	String expected = 
    		"{\"value1\":1,\"value2\":\"blub\",\"value3\":2,\"value5\":3,\"value4\":" +
    		"\"fasel\",\"intArray\":[5,6,7,8,9],\"value6\":true,\"value7\":false,\"value8\":1000," +
    		"\"value9\":10.23,\"value10\":9.23,\"value11\":17,\"test\":" +
    		"{\"mys\":\"bla\",\"mylist\":[\"entry1\",\"entry2\",\"entry3\",\"entry4\",\"entry5\"]," +
    		"\"map\":{\"key1\":{\"innerfield\":\"innerfield_1\"}," +
    		"\"key2\":{\"innerfield\":\"innerfield_2\"}," +
    		"\"key3\":{\"innerfield\":\"innerfield_3\"}}}}";
        AnnotatedTestClass c = new AnnotatedTestClass();
        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        String json = encoder.encode(c);
        TestCase.assertEquals(expected, json);
    }
    
    @Test
    public void testMultilineStringClass() throws Exception {
    	MultilineAnnotatedTestClass c = new MultilineAnnotatedTestClass();
    	JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        String json = encoder.encode(c);
        
		char[] charArray = new char[19];
		int i = 0;
		charArray[i++] = '{';
		charArray[i++] = '"';
		charArray[i++] = 'm';
		charArray[i++] = 'y';
		charArray[i++] = 's';
		charArray[i++] = '"';
		charArray[i++] = ':';
		charArray[i++] = '"';
		charArray[i++] = 'b';
		charArray[i++] = 'l';
		charArray[i++] = 'a';
		charArray[i++] = '\\';
		charArray[i++] = 'n';
		charArray[i++] = 't';
		charArray[i++] = 'e';
		charArray[i++] = 's';
		charArray[i++] = 't';
		charArray[i++] = '"';
		charArray[i++] = '}';
		
		String part1 = new String(charArray);
		
		TestCase.assertEquals(part1, json);
    }
    
    @Test
    public void testReplaceLineBreaksWithClass() throws Exception {
    	MultilineAnnotatedTestClass2 c = new MultilineAnnotatedTestClass2();
    	JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        String json = encoder.encode(c);
        TestCase.assertEquals("{\"mys\":\"bla\\ntest\"}", json);
    }
    
    @Test
    public void testSpecialChar() throws Exception {
    	SpecialCharAnnotatedTestClass c = new SpecialCharAnnotatedTestClass(); 
    	JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        String json = encoder.encode(c);
        TestCase.assertEquals("{\"value\":\"b[l]u{b}\\\"test\"}", json);
    }

    @Test
    public void testStringEscapeFormat() throws JSONException {
        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        String input = "text\"\\/\b\f\n\r\t\000\037\177\u0080\u00E9\uD83D\uDE00";
        String escaped = "text\\\"\\\\/\\b\\f\\n\\r\\t\\u0000\\u001F\177\\u0080\\u00E9\\uD83D\\uDE00";

        Assert.assertEquals("\"" + escaped + "\"", encoder.encode(input));
        Assert.assertEquals("{\"" + escaped + "\":true}",
                encoder.encode(Collections.singletonMap(input, true)));
    }

    @Test
    public void testTreeSet() throws Exception {
        AnnotatedTreeSetTestClass c = new AnnotatedTreeSetTestClass();

        Set<String> values = new TreeSet<String>();
        values.add("beta");
        values.add("alpha");
        values.add("gamma");
        values.add("delta");
        values.add("epsilon");

        c.setValue(values);

        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        String json = encoder.encode(c);

        TestCase.assertEquals("{\"value\":[\"alpha\",\"beta\",\"delta\",\"epsilon\",\"gamma\"]}", json);
    }

    @Test
    public void testExtension() throws Exception {
        ExtendAnnotatedClass extend = new ExtendAnnotatedClass();
        extend.setTest("HALLO");
        extend.setTest1("WELT");
        extend.setTest2(true);
        extend.setTest3(false);
        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        String json = encoder.encode(extend);
        TestCase.assertEquals("{\"test\":\"HALLO\",\"test1\":\"WELT\",\"test2\":true,\"test3\":false}", json);
    }

    @Test
    public void testMethodEncoding() throws Exception {
        AnnotatedMethodsInClass clazz = new AnnotatedMethodsInClass();
        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        String json = encoder.encode(clazz);

        TestCase.assertEquals("{\"value\":\"myvalue\",\"someOtherValue\":\"other\"}", json);
    }

    @Test
    public void testInheritedPublicMethodEncoding() throws JSONException {
        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        Assert.assertEquals("{\"inherited\":\"parent\"}", encoder.encode(new MethodChild()));
    }

    @Test
    public void testNestedMapEncoding() throws Exception {
        Map<String, Object> inner = new HashMap<String, Object>();
        inner.put("name", "value");

        Map<String, Object> map = new HashMap<String, Object>();
        map.put("inner", inner);

        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        String json = encoder.encode(map);

        TestCase.assertEquals("{\"inner\":{\"name\":\"value\"}}", json);
    }

    @Test
    public void testSupportedMapKeysUseStringNames() throws JSONException {
        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        Assert.assertEquals("{\"a\\\"b\":true}", encoder.encode(Collections.singletonMap("a\"b", true)));
        Assert.assertEquals("{\"42\":true}", encoder.encode(Collections.singletonMap(42, true)));
        Assert.assertEquals("{\"READY\":true}", encoder.encode(Collections.singletonMap(Status.READY, true)));

        String id = "12345678-1234-1234-1234-123456789abc";
        Assert.assertEquals("{\"" + id + "\":true}", encoder.encode(Collections.singletonMap(UUID.fromString(id), true)));
    }

    @Test
    public void testUnsupportedMapKeyDoesNotCallToString() {
        AtomicBoolean converted = new AtomicBoolean();
        Object key = new Object() {
            @Override
            public String toString() {
                converted.set(true);
                return "custom";
            }
        };

        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        JSONException error = Assert.assertThrows(JSONException.class,
                () -> encoder.encode(Collections.singletonMap(key, true)));
        Assert.assertEquals("Unsupported JSON map key type: " + key.getClass().getName(), error.getMessage());
        Assert.assertFalse(converted.get());
    }

    @Test
    public void testNullMapKeyThrowsJSONException() {
        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        JSONException error = Assert.assertThrows(JSONException.class,
                () -> encoder.encode(Collections.singletonMap(null, true)));
        Assert.assertEquals("JSON map keys cannot be null", error.getMessage());
    }

    @Test(expected = JSONException.class)
    public void testSelfReferencingMapThrowsJSONException() throws Exception {
        Map<String, Object> map = new HashMap<String, Object>();
        map.put("t", map);

        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        encoder.encode(map);
    }

    @Test(expected = JSONException.class)
    public void testSelfReferencingListThrowsJSONException() throws Exception {
        List<Object> list = new ArrayList<Object>();
        list.add(list);

        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        encoder.encode(list);
    }

    @Test
    public void testDefaultNestingLimit() throws JSONException {
        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
        assertNestedChild(32, encoder.encode(nestedMaps(32)));

        Object value = nestedMaps(33);
        JSONException error = Assert.assertThrows(JSONException.class, () -> encoder.encode(value));
        Assert.assertEquals("Maximum JSON nesting depth of 32 exceeded", error.getMessage());
        Assert.assertTrue(error.getCause() instanceof JSONDepthLimitException);
        assertNestedChild(33, new JSONAnnotationEncoder(33).encode(value));
    }

    @Test
    public void testAnnotatedObjectsAtDefaultNestingLimit() throws JSONException {
        NestedValue value = null;
        for (int level = 0; level < 32; level++) {
            value = new NestedValue(value);
        }
        assertNestedChild(32, new JSONAnnotationEncoder().encode(value));
    }

    @Test
    public void testCustomNestingLimitForEachPath() throws JSONException {
        Map<String, String> child = Collections.singletonMap("value", "[]{}");
        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder(2);
        Assert.assertEquals("{\"value\":\"[]{}\"}", encoder.encode(child));
        Assert.assertEquals("[{\"value\":\"[]{}\"},{\"value\":\"[]{}\"}]", encoder.encode(Arrays.asList(child, child)));
        Assert.assertEquals("[]", new JSONAnnotationEncoder(1).encode(new Object[0]));
    }

    @Test
    public void testNestingLimitForAnnotatedObjectsAndArrays() throws JSONException {
        NestedValue value = new NestedValue(new Object[]{Collections.singletonMap("value", true)});
        JSONAnnotationEncoder encoder = new JSONAnnotationEncoder(2);
        JSONException error = Assert.assertThrows(JSONException.class,
                () -> encoder.encode(value, new StringBuilder(), null));
        Assert.assertEquals("Maximum JSON nesting depth of 2 exceeded", error.getMessage());
        Assert.assertEquals("{\"child\":[{\"value\":true}]}", new JSONAnnotationEncoder(3).encode(value));
        Assert.assertEquals("{\"child\":[]}", encoder.encode(new NestedValue(new Object[0])));
    }

    @Test
    public void testEncoderNestingLimitMustBePositive() {
        Assert.assertThrows(IllegalArgumentException.class, () -> new JSONAnnotationEncoder(0));
    }

    private static Object nestedMaps(int depth) {
        Object value = null;
        for (int level = 0; level < depth; level++) {
            value = Collections.singletonMap("child", value);
        }
        return value;
    }

    private static void assertNestedChild(int depth, String actual) {
        StringBuilder expected = new StringBuilder();
        for (int level = 0; level < depth; level++) {
            expected.append("{\"child\":");
        }
        expected.append("null");
        for (int level = 0; level < depth; level++) {
            expected.append('}');
        }
        Assert.assertEquals(expected.toString(), actual);
    }

    public static class MethodParent {
        @JSON
        public String getInherited() {
            return "parent";
        }

        @JSON
        protected String getExcluded() {
            return "excluded";
        }

        public String getUnannotated() {
            return "unannotated";
        }
    }

    @JSON
    public static class MethodChild extends MethodParent {
    }

    private enum Status {
        READY;

        @Override
        public String toString() {
            return "ready";
        }
    }

    @JSON
    public static class NestedValue {
        private final Object child;

        NestedValue(Object child) {
            this.child = child;
        }

        @JSON
        public Object getChild() {
            return child;
        }
    }

}
