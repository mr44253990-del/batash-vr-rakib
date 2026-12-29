package com.rakibfriendgroup.batashvr

import com.rakibfriendgroup.batashvr.vr.GlUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Team G QA — GlUtils-এর JVM-এ যাচাইযোগ্য অংশ।
 *
 * GlUtils-এ (Team A) কোনো pure distortion-math function নেই — distortion
 * হিসাবটা DISTORTION_FS shader-এর ভিতরে (scale = 1 + k*r^2)। তাই এখানে
 * shader string-এর contract (uniform-এর নাম, texture sampling, gl_FragColor)
 * যাচাই করা হয়; আসল বাঁক ঠিক হচ্ছে কিনা তা GL/phone ছাড়া যাচাই সম্ভব নয়
 * (QA-BN.md দেখো)। ভবিষ্যতে pure function এলে শেষ test-টা নিজে থেকে চালু হবে।
 *
 * কোনো Android/GL call করা হয় না — শুধু const string আর java.nio buffer।
 */
class GlUtilsTest {

    @Test
    fun distortionFragmentShader_hasContractUniforms() {
        val fs = GlUtils.DISTORTION_FS
        assertTrue("shader ফাঁকা নয়", fs.isNotBlank())
        // Team D (cinema) এই uniform নামগুলোর উপর নির্ভর করে — বদলালে ভাঙবে
        for (uniform in listOf(
            "uTexture", "uStrength", "uChromatic", "uVignette", "uEyeCenter"
        )) {
            assertTrue("DISTORTION_FS-এ uniform নেই: $uniform", fs.contains(uniform))
        }
        assertTrue("sampler2D থাকতে হবে", fs.contains("sampler2D"))
        assertTrue("texture2D দিয়ে sample করতে হবে", fs.contains("texture2D"))
        assertTrue("gl_FragColor লিখতে হবে (GLES 2.0)", fs.contains("gl_FragColor"))
        assertTrue("void main থাকতে হবে", fs.contains("void main"))
        assertTrue("varying vTexCoord থাকতে হবে", fs.contains("vTexCoord"))
    }

    @Test
    fun floatBuffer_copiesDataAtPositionZero() {
        val data = floatArrayOf(1f, -2f, 3.5f, 0f)
        val buffer = GlUtils.floatBuffer(data)
        assertEquals(data.size, buffer.capacity())
        assertEquals(0, buffer.position())
        for (i in data.indices) {
            assertEquals(data[i].toDouble(), buffer.get(i).toDouble(), 0.0001)
        }
    }

    /**
     * Pure distortion function (Float) -> Float থাকলে তার মৌলিক ধর্ম যাচাই:
     * কেন্দ্রে (r=0) সরণ শূন্য, আর মান finite। এখন এমন function নেই বলে
     * test skip হয় — skip মানেই "distortion math unit test-এ যাচাই হয়নি",
     * সেটা QA-BN.md-তে স্পষ্ট লেখা আছে।
     */
    @Test
    fun pureDistortionFunction_ifPresent_behavesAtCenter() {
        // Reflection GlUtils-এর সব method-এর signature ছোঁয়; Android class
        // (Bitmap ইত্যাদি) classpath-এ না থাকলে (খাঁটি JVM-এ চালালে) এটা
        // NoClassDefFoundError দিতে পারে — তখন fail নয়, skip।
        // Gradle unit test-এ android.jar stub থাকে বলে সেখানে ঠিক চলবে।
        val method = try {
            GlUtils::class.java.methods.firstOrNull { m ->
                val name = m.name.lowercase()
                (name.contains("distort") || name.contains("barrel")) &&
                    m.parameterTypes.contentEquals(arrayOf(Float::class.javaPrimitiveType)) &&
                    m.returnType == Float::class.javaPrimitiveType
            }
        } catch (e: NoClassDefFoundError) {
            null
        }
        assumeTrue(
            "GlUtils-এ pure distortion function নেই — এই test skip",
            method != null
        )
        val atCenter = method!!.invoke(GlUtils, 0f) as Float
        assertEquals("কেন্দ্রে সরণ শূন্য হতে হবে", 0.0, atCenter.toDouble(), 0.001)
        val atEdge = method.invoke(GlUtils, 0.5f) as Float
        assertTrue("মান finite হতে হবে: $atEdge", atEdge.isFinite())
    }
}
