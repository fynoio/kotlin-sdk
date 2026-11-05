package io.fyno.totp

import android.content.Context
import android.os.Build
import android.util.Base64
import android.util.Log
import androidx.annotation.RequiresApi
import com.google.gson.Gson
import io.fyno.totp.helpers.DatabaseHelper
import io.fyno.totp.models.TotpConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.security.InvalidKeyException
import java.security.NoSuchAlgorithmException
import java.util.*
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.experimental.and
import kotlin.math.pow

class FynoTOTP(context: Context) {

    private val TAG = "FynoTOTP"

    private val keyStorage = KeyStorage()
    private val dbHelper = DatabaseHelper.getInstance(context)
    private val gson = Gson()

    // Define status as constants
    private val STATUS_ACTIVE = 1
    private val STATUS_INACTIVE = 0

    fun init(wsid: String, distinctId: String, callback: (Result<Unit>) -> Unit) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val uuid = getDeviceUuid()
                dbHelper.initFynoConfig(wsid, distinctId, uuid)
                withContext(Dispatchers.Main) {
                    callback(Result.success(Unit))
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    callback(Result.failure(e))
                }
            }
        }
    }

    private fun getDeviceUuid(): String {
        return dbHelper.getDeviceUuid() ?: UUID.randomUUID().toString()
    }

    fun registerTenant(tenantId: String, tenantLabel: String, totpToken: String, callback: (Result<Unit>) -> Unit) {
        Log.d(TAG, "registerTenant called for tenant=$tenantId label=$tenantLabel tokenPresent=${totpToken.isNotBlank()}")
        CoroutineScope(Dispatchers.IO).launch {
            try {
                dbHelper.registerTenant(tenantId, tenantLabel)
                Log.d(TAG, "dbHelper.registerTenant completed for $tenantId")
                setKey(tenantId, totpToken, STATUS_ACTIVE).getOrThrow()
                Log.d(TAG, "setKey succeeded for $tenantId")
                withContext(Dispatchers.Main) {
                    callback(Result.success(Unit))
                }
            } catch (e: Exception) {
                Log.e(TAG, "registerTenant failed for $tenantId", e)
                withContext(Dispatchers.Main) {
                    callback(Result.failure(e))
                }
            }
        }
    }

    fun setConfig(tenantId: String, config: TotpConfig, callback: (Result<Unit>) -> Unit) {
        Log.d(TAG, "setConfig called for tenant=$tenantId config=$config")
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val configJson = gson.toJson(config)
                dbHelper.setConfig(tenantId, configJson)
                Log.d(TAG, "dbHelper.setConfig completed for $tenantId")
                withContext(Dispatchers.Main) {
                    callback(Result.success(Unit))
                }
            } catch (e: Exception) {
                Log.e(TAG, "setConfig failed for $tenantId", e)
                withContext(Dispatchers.Main) {
                    callback(Result.failure(e))
                }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.M)
    private suspend fun setKey(tenantId: String, totpToken: String, status: Int): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val alias = "fyno_totp_secret_$tenantId"
            Log.d(TAG, "setKey encrypting for $tenantId alias=$alias tokenPresent=${totpToken.isNotBlank()}")
            val (encryptedSecret, iv) = keyStorage.encryptSecret(alias, totpToken)
            val encryptedSecretBase64 = Base64.encodeToString(encryptedSecret, Base64.NO_WRAP)
            val ivBase64 = Base64.encodeToString(iv, Base64.NO_WRAP)
            dbHelper.setKey(tenantId, encryptedSecretBase64, ivBase64, status)
            Log.d(TAG, "dbHelper.setKey saved for $tenantId")
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "setKey failed for $tenantId", e)
            Result.failure(e)
        }
    }
    @RequiresApi(Build.VERSION_CODES.M)
    fun getTotp(tenantId: String, callback: (Result<String?>) -> String) {
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val totpData = dbHelper.getTotpData(tenantId)
                if (totpData == null || totpData.status != STATUS_ACTIVE) {
                    withContext(Dispatchers.Main) { callback(Result.success(null)) }
                    return@launch
                }

                val encryptedSecret = Base64.decode(totpData.encryptedSecret, Base64.NO_WRAP)
                val iv = Base64.decode(totpData.iv, Base64.NO_WRAP)

                val alias = "fyno_totp_secret_$tenantId"
                val secretStr = keyStorage.decryptSecret(alias, encryptedSecret, iv)

                // Treat the decrypted secret as ASCII text (raw bytes) for HMAC key
                val secretBytes = try {
                    secretStr.toByteArray(Charsets.US_ASCII)
                } catch (e: Exception) {
                    // fallback to platform default encoding
                    secretStr.toByteArray()
                }

                val config = totpData.config

                val otp = generateTOTP(
                    secret = secretBytes,
                    digits = config.digits,
                    algorithm = config.algorithm,
                    period = config.period
                )
                withContext(Dispatchers.Main) {
                    callback(Result.success(otp))
                }
            } catch (e: Exception) {
                Log.e(TAG, "getTotp failed for $tenantId", e)
                withContext(Dispatchers.Main) {
                    callback(Result.failure(e))
                }
            }
        }
    }

    // Simple Base32 decoder (RFC4648, ignores padding and whitespace)
    private fun base32Decode(input: String): ByteArray {
        val base32Chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val cleaned = input.trim().replace("=", "").replace(" ", "").replace("\t", "").uppercase(Locale.US)
        val out = ByteArray((cleaned.length * 5) / 8)
        var buffer = 0
        var bitsLeft = 0
        var index = 0
        for (ch in cleaned) {
            val val5 = base32Chars.indexOf(ch)
            if (val5 == -1) continue
            buffer = (buffer shl 5) or val5
            bitsLeft += 5
            if (bitsLeft >= 8) {
                bitsLeft -= 8
                out[index++] = ((buffer shr bitsLeft) and 0xFF).toByte()
            }
        }
        return if (index == out.size) out else out.copyOf(index)
    }

    @Throws(NoSuchAlgorithmException::class, InvalidKeyException::class)
    private fun generateTOTP(
        secret: ByteArray,
        time: Long = System.currentTimeMillis() / 1000,
        digits: Int,
        algorithm: String,
        period: Int
    ): String {
        val counter = time / period
        val counterBytes = ByteBuffer.allocate(8).putLong(counter).array()
        val mac = Mac.getInstance("Hmac$algorithm")
        // Use matching Hmac key algorithm
        mac.init(SecretKeySpec(secret, "Hmac$algorithm"))
        val hash = mac.doFinal(counterBytes)
        val offset = (hash[hash.size - 1] and 0x0F).toInt()
        val truncatedHash = ByteBuffer.wrap(hash, offset, 4).int and 0x7FFFFFFF
        val otp = truncatedHash % (10.0.pow(digits.toDouble())).toInt()
        return otp.toString().padStart(digits, '0')
    }

    @RequiresApi(Build.VERSION_CODES.M)
    fun revokeTenant(tenantId: String, callback: (Result<Unit>) -> Unit) {
        Log.d(TAG, "revokeTenant called for tenant=$tenantId")
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val alias = "fyno_totp_secret_$tenantId"

                // Attempt to remove stored secret from KeyStorage (ignore failures but log)
                try {
                    keyStorage.deleteKey(alias)
                    Log.d(TAG, "keyStorage.deleteKey succeeded for $tenantId")
                } catch (e: Exception) {
                    Log.w(TAG, "keyStorage.deleteKey failed for $tenantId", e)
                }

                // Remove tenant enrolment data from database
                dbHelper.deleteTenant(tenantId)
                Log.d(TAG, "dbHelper.deleteTenant completed for $tenantId")

                withContext(Dispatchers.Main) {
                    callback(Result.success(Unit))
                }
            } catch (e: Exception) {
                Log.e(TAG, "revokeTenant failed for $tenantId", e)
                withContext(Dispatchers.Main) {
                    callback(Result.failure(e))
                }
            }
        }
    }
}