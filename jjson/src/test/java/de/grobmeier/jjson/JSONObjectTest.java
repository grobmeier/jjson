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
package de.grobmeier.jjson;

import junit.framework.TestCase;

import org.junit.Assert;
import org.junit.Test;

import java.util.Map;

/**
 * 
 */
public class JSONObjectTest {

    /**
     * Test method
     */
    @Test
    public final void testPut() {
        JSONObject object = new JSONObject();
        object.put("mykey", new JSONString("myvalue"));
        TestCase.assertEquals("{\"mykey\":\"myvalue\"}",object.toJSON());
        
        object = new JSONObject();
        object.put("mykey", new JSONString("myvalue"));
        object.put("mykey2", new JSONString("myvalue2"));

        Assert.assertEquals("\"myvalue\"", object.getValue().get("mykey").toJSON());
        Assert.assertEquals("\"myvalue2\"", object.getValue().get("mykey2").toJSON());

        object = new JSONObject();
        JSONObject object2 = new JSONObject();
        object2.put("objykey", new JSONString("objvalue"));
        object.put("blub", object2);
        TestCase.assertEquals(
                "{\"blub\":{\"objykey\":\"objvalue\"}}", object.toJSON());
        
        object = new JSONObject();
        JSONArray array = new JSONArray();
        array.add(new JSONString("blub"));
        array.add(new JSONString("blub2"));
        object.put("blubs", array);
        TestCase.assertEquals("{\"blubs\":[\"blub\",\"blub2\"]}",object.toJSON());
        
        object = new JSONObject();
        object.put("bool", JSONBoolean.TRUE);
        TestCase.assertEquals("{\"bool\":true}",object.toJSON());

        object = new JSONObject();
        object.put("bool", JSONBoolean.FALSE);
        TestCase.assertEquals("{\"bool\":false}",object.toJSON());
        
        JSONObject o = new JSONObject();
        o.put("my", new JSONNumber(14440.123E+5));
        TestCase.assertEquals("{\"my\":1.4440123E9}",o.toJSON());
    }

    @Test
    public void rejectsInvalidNumberTokens() {
        for (String text : new String[] {"0,\"admin\":true", null, "", "1,2", "[]", "{}", "true",
                "null", "1 2", " 1", "1\n", "1x", "+1", ".5", "01", "-01", "1.", "1e+", "\u0661",
                "NaN", "Infinity", "-Infinity"}) {
            Assert.assertThrows(NumberFormatException.class, () -> new JSONNumber(text));
        }
    }

    @Test
    public void rejectsNonFiniteNumbers() {
        for (double value : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            Assert.assertThrows(NumberFormatException.class, () -> new JSONNumber(value));
            Assert.assertThrows(NumberFormatException.class, () -> new JSONNumber((float) value));
        }
    }

    @Test
    public void preservesOneNumberInEachContainer() {
        for (String text : new String[] {"0", "-0", "12", "-0.50", "1e+20", "2.30E-9999"}) {
            JSONNumber number = new JSONNumber(text);
            JSONObject object = new JSONObject();
            object.put("n", number);
            JSONArray array = new JSONArray();
            array.add(number);
            Assert.assertEquals("{\"n\":" + text + "}", object.toJSON());
            Assert.assertEquals("[" + text + "]", array.toJSON());
        }
        Assert.assertEquals("-0.0", new JSONNumber(-0.0f).toJSON());
        Assert.assertEquals("1.20", new JSONNumber(new java.math.BigDecimal("1.20")).toJSON());
    }
}
