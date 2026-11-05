package io.fyno.totp

import org.junit.Assert.assertEquals
import org.junit.Test

/** RFC 6238 Appendix B vectors (8 digits, 30s period, ASCII seeds). */
class TotpVectorsTest {
    // The constructor touches AndroidKeyStore and SQLite, so skip it; generateTOTP is pure.
    private val sdk: FynoTOTP = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe")
        .apply { isAccessible = true }.get(null)
        .let { u -> u.javaClass.getMethod("allocateInstance", Class::class.java).invoke(u, FynoTOTP::class.java) as FynoTOTP }

    private val generate = FynoTOTP::class.java.getDeclaredMethod(
        "generateTOTP", ByteArray::class.java, Long::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java, Int::class.javaPrimitiveType,
    ).apply { isAccessible = true }

    private fun otp(seed: String, time: Long, alg: String) = generate.invoke(sdk, seed.toByteArray(), time, 8, alg, 30) as String

    private val sha1 = "12345678901234567890"
    private val sha256 = "12345678901234567890123456789012"
    private val sha512 = "1234567890123456789012345678901234567890123456789012345678901234"

    @Test fun matchesRfc6238() {
        assertEquals("94287082", otp(sha1, 59, "SHA1"))
        assertEquals("07081804", otp(sha1, 1111111109, "SHA1"))
        assertEquals("46119246", otp(sha256, 59, "SHA256"))
        assertEquals("68084774", otp(sha256, 1111111109, "SHA256"))
        assertEquals("90693936", otp(sha512, 59, "SHA512"))
        assertEquals("25091201", otp(sha512, 1111111109, "SHA512"))
        assertEquals("69279037", otp(sha1, 2000000000, "SHA1"))
        assertEquals("65353130", otp(sha1, 20000000000, "SHA1"))
    }

    @Test fun sixDigitsIsTheLastSixOfTheTruncation() {
        val six = generate.invoke(sdk, sha1.toByteArray(), 59L, 6, "SHA1", 30) as String
        assertEquals("287082", six)
    }
}
