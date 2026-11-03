package io.fyno.core

import io.fyno.core.utils.FynoUtils
import io.fyno.core.helpers.Config
import io.fyno.core.utils.FynoContextCreator
import io.fyno.core.utils.FynoConstants
import org.json.JSONArray
import org.json.JSONObject

object FynoUser {
    private const val TAG = "FynoUser"
    /** Always stores the token (so it is never lost); sends it when the identity or token state changed. */
    private fun updatePush(tokenType: String, token: String) {
        val db = FynoContextCreator.sqlDataHelper ?: return
        db.insertConfigByKey(Config(key = "fyno_${tokenType}_token", value = token))
        val identity = getIdentity()
        if (identity.isEmpty() || getWorkspace().isEmpty()) return
        val permissions = if (FynoCore.areNotificationPermissionsEnabled()) 1 else 0
        val signature = "$identity|$token|$permissions"
        if (db.getConfigByKey("fyno_${tokenType}_sig").value == signature) return
        val body = JSONObject().put("channel", JSONObject().put("push", JSONArray().put(JSONObject()
            .put("token", "$tokenType:$token")
            .put("integration_id", getFynoIntegration())
            .put("status", permissions))))
        FynoCore.send("update_channel", body, "PATCH", profile = identity)
        db.insertConfigByKey(Config(key = "fyno_${tokenType}_sig", value = signature))
    }

    /** Re-sends stored push tokens, e.g. after a token arrived before the profile existed. */
    internal fun syncTokens() {
        getFcmToken()?.takeIf { it.isNotEmpty() }?.let { updatePush("fcm_token", it) }
        getMiToken()?.takeIf { it.isNotEmpty() }?.let { updatePush("mi_token", it) }
    }

    private fun updateInapp(token: String, integrationId: String) {
        if (getIdentity().isEmpty() || getWorkspace().isEmpty()) return
        val body = JSONObject().put("channel", JSONObject().put("inapp", JSONArray().put(JSONObject()
            .put("token", token).put("integration_id", integrationId).put("status", 1))))
        FynoCore.send("update_channel", body, "PATCH", profile = token)
        FynoContextCreator.sqlDataHelper?.insertConfigByKey(Config(key = "fyno_inapp_token", value = token))
    }

    private fun updateChannel(channel: String, token: String) {
        if (getIdentity().isEmpty() || getWorkspace().isEmpty()) return
        FynoCore.send("update_channel", JSONObject().put("channel", JSONObject().put(channel, token)), "PATCH", profile = getIdentity())
        FynoContextCreator.sqlDataHelper?.insertConfigByKey(Config(key = "fyno_${channel}", value = token))
    }

    private fun getToken(tokenType: String): String? {
        return FynoContextCreator.sqlDataHelper?.getConfigByKey("fyno_${tokenType}_token")?.value
    }

    private fun getIntegrationId(tokenType: String): String {
        return when (tokenType) {
            "fcm_token" -> getFcmIntegration()
            "mi_token" -> getMiIntegration()
            else -> ""
        }
    }

    fun identify(distinctId: String) {
        FynoContextCreator.sqlDataHelper?.insertConfigByKey(Config(key = "fyno_distinct_id", value = distinctId))
    }

    fun getIdentity(): String {
        val distinctId = FynoContextCreator.sqlDataHelper?.getConfigByKey("fyno_distinct_id")?.value
            ?: ""
        return distinctId
    }

    fun setFcmToken(token: String) {
        updatePush("fcm_token", token)
    }

    fun getFcmToken(): String? {
        return getToken("fcm_token")
    }

    fun setMiToken(token: String) {
        updatePush("mi_token", token)
    }

    fun getMiToken(): String? {
        return getToken("mi_token")
    }

    fun setApnsToken(token: String) {
        updatePush("apns_token", token)
    }

    fun getApnsToken(): String {
        return FynoContextCreator.sqlDataHelper?.getConfigByKey("fyno_apns_token")?.value ?: ""
    }

    fun setEmail(email: String) {
        updateChannel("email", email)
    }

    fun getEmail(): String {
        return FynoContextCreator.sqlDataHelper?.getConfigByKey("fyno_email")?.value ?: ""
    }

    fun setMobile(mobile: String) {
        updateChannel("sms", mobile)
    }

    fun getMobile(): String {
        return getToken("mobile") ?: ""
    }

    fun setWhatsapp(mobile: String) {
        updateChannel("whatsapp", mobile)
    }

    fun getWhatsapp(): String {
        return getToken("wa_mobile") ?: ""
    }

    fun setWorkspace(workspaceId: String) {
        FynoContextCreator.sqlDataHelper?.insertConfigByKey(Config(key = "fyno_wsid", value = workspaceId))
    }

    fun getWorkspace(): String {
        return FynoContextCreator.sqlDataHelper?.getConfigByKey("fyno_wsid")?.value ?: ""
    }

    fun setFynoIntegration(integrationId: String) {
        FynoContextCreator.sqlDataHelper?.insertConfigByKey(Config(key = "fyno_integration_id", value = integrationId))
    }

    fun getFynoIntegration(): String {
        return FynoContextCreator.sqlDataHelper?.getConfigByKey("fyno_integration_id")?.value ?: ""
    }

    fun setFcmIntegration(integrationId: String) {
        FynoContextCreator.sqlDataHelper?.insertConfigByKey(Config(key = "fyno_fcm_integration_id", value = integrationId))
    }

    fun getFcmIntegration(): String {
        return FynoContextCreator.sqlDataHelper?.getConfigByKey("fyno_fcm_integration_id")?.value ?: ""
    }

    fun setMiIntegration(integrationId: String) {
        FynoContextCreator.sqlDataHelper?.insertConfigByKey(Config(key = "fyno_mi_integration_id", value = integrationId))
    }

    fun getMiIntegration(): String {
        return FynoContextCreator.sqlDataHelper?.getConfigByKey("fyno_mi_integration_id")?.value ?: ""
    }

    fun setBaseUrl(baseUrl: String) {
        FynoContextCreator.sqlDataHelper?.insertConfigByKey(Config(key = "fyno_base_url", value = baseUrl))
    }

    fun getBaseUrl(): String {
        return FynoContextCreator.sqlDataHelper?.getConfigByKey("fyno_base_url")?.value?.takeIf { it.isNotEmpty() }
            ?: FynoConstants.DEFAULT_BASE_URL
    }

    fun setApi(secret: String) {
        FynoContextCreator.sqlDataHelper?.insertConfigByKey(Config(key = "fyno_ws_secret", value = secret))
    }

    fun getApi(): String {
        return FynoContextCreator.sqlDataHelper?.getConfigByKey("fyno_ws_secret")?.value ?: ""
    }

    fun setUserName(name: String) {
        FynoContextCreator.sqlDataHelper?.insertConfigByKey(Config(key = "fyno_user_name", value = name))
    }

    fun getUserName(): String {
        return FynoContextCreator.sqlDataHelper?.getConfigByKey("fyno_user_name")?.value ?: ""
    }

    fun setJWTToken(jwtToken:String){
        FynoContextCreator.sqlDataHelper?.insertConfigByKey(Config(key = "jwt_token", value = jwtToken))
    }

    fun getJWTToken(): String{
        return FynoContextCreator.sqlDataHelper?.getConfigByKey("jwt_token")?.value ?: ""
    }

    fun setInapp(distinct_id: String, integrationId: String){
        updateInapp(distinct_id, integrationId);
    }

    fun getInapp(): String {
        return FynoContextCreator.sqlDataHelper?.getConfigByKey("fyno_inapp_token")?.value ?: ""
    }
}