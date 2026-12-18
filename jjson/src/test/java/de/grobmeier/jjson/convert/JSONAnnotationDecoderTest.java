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

import java.math.BigDecimal;
import java.math.BigInteger;

import org.junit.Assert;
import org.junit.Test;

public class JSONAnnotationDecoderTest {

    public static class Invoice {
        private int count = 42;
        private BigDecimal total;
        private BigInteger reference;
        private Double rate;
        private Long limit;

        public void setCount(int count) { this.count = count; }
        public void setTotal(BigDecimal total) { this.total = total; }
        public void setReference(BigInteger reference) { this.reference = reference; }
        public void setRate(Double rate) { this.rate = rate; }
        public void setLimit(Long limit) { this.limit = limit; }
    }

    public static class Overloaded {
        public void setValue(int value) { Assert.fail("Ambiguous int setter"); }
        public void setValue(long value) { Assert.fail("Ambiguous long setter"); }
    }

    @Test
    public void bindsNumericSettersWithoutTruncation() throws Exception {
        JSONAnnotationDecoder decoder = new JSONAnnotationDecoder();
        Invoice invoice = decoder.decode(Invoice.class,
                "{\"count\": 7, \"total\":12.34567890123456789, \"reference\":123456789012345678901234,"
                        + "\"rate\":0.125,\"limit\":9223372036854775807}");
        Assert.assertEquals(7, invoice.count);
        Assert.assertEquals(new BigDecimal("12.34567890123456789"), invoice.total);
        Assert.assertEquals(new BigInteger("123456789012345678901234"), invoice.reference);
        Assert.assertEquals(Double.valueOf(0.125), invoice.rate);
        Assert.assertEquals(Long.valueOf(Long.MAX_VALUE), invoice.limit);
        Assert.assertEquals(100, decoder.decode(Invoice.class, "{\"count\":1e2}").count);
        Assert.assertEquals(42, decoder.decode(Invoice.class, "{\"count\":null}").count);
    }

    @Test
    public void reportsFailedNumericConversions() {
        JSONAnnotationDecoder decoder = new JSONAnnotationDecoder();
        for (String value : new String[] {"1.25", "2147483648", "-2147483649"}) {
            JSONException error = Assert.assertThrows(JSONException.class,
                    () -> decoder.decode(Invoice.class, "{\"count\":" + value + "}"));
            Assert.assertTrue(error.getMessage().contains("setCount"));
        }
        Assert.assertThrows(JSONException.class, () -> decoder.decode(Invoice.class, "{\"rate\":1e400}"));
        Assert.assertThrows(JSONException.class, () -> decoder.decode(Invoice.class, "{\"rate\":1e-400}"));
        Assert.assertThrows(JSONException.class, () -> decoder.decode(Invoice.class, "{\"other\":1}"));
        Assert.assertThrows(JSONException.class, () -> decoder.decode(Overloaded.class, "{\"value\":1}"));
    }

    @Test
    public void testDecode() throws Exception {
        JSONAnnotationDecoder decoder = new JSONAnnotationDecoder();
        AnnotatedSetTestClass result = 
            decoder.decode(AnnotatedSetTestClass.class, 
                    "{\"test1\":\"mytestvalue\",\"test2\":true,\"test3\":true," +
                    "\"nested\":{\"mystring\":\"blubber\"}," +
                    "\"nestedStringList\":[\"nested1\",\"nested2\",\"nested3\"]," +
                    "\"primitiveString\":[\"nestedX1\",\"nestedX2\",\"nestedX3\"]" +
                    "}");
        Assert.assertEquals("mytestvalue",result.getTest1());
        Assert.assertEquals(true,result.isTest2());
        Assert.assertEquals(Boolean.TRUE,result.getTest3());
        Assert.assertEquals("blubber",result.getNested().getMystring());
        Assert.assertEquals(3,result.getNestedStringList().size());
        Assert.assertEquals(3,result.getPrimitiveString().length);
    }

    @Test
    public void testCustomNestingLimitBeforeBinding() throws JSONException {
        JSONAnnotationDecoder decoder = new JSONAnnotationDecoder(1);
        JSONException exception = Assert.assertThrows(JSONException.class,
                () -> decoder.decode(AnnotatedSetTestClass.class, "{\"nested\":{\"mystring\":\"value\"}}"));
        Assert.assertEquals("Maximum JSON nesting depth of 1 exceeded", exception.getMessage());
        Assert.assertTrue(exception.getCause() instanceof JSONDepthLimitException);

        AnnotatedSetTestClass result = decoder.decode(AnnotatedSetTestClass.class, "{\"test1\":\"value\"}");
        Assert.assertEquals("value", result.getTest1());
    }

    @Test
    public void testNestingLimitMustBePositive() {
        Assert.assertThrows(IllegalArgumentException.class, () -> new JSONAnnotationDecoder(0));
    }
}
