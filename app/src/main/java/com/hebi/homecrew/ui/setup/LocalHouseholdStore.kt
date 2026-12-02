package com.hebi.homecrew.ui.setup

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class LocalHouseholdStore(context: Context) {
    private val preferences = context.getSharedPreferences("homecrew_setup_v1", Context.MODE_PRIVATE)

    fun load(): HouseholdSetup? {
        val stored = preferences.getString("household", null) ?: return null
        return try {
            decodeLocalHousehold(stored)
        } catch (_: JSONException) {
            null
        }
    }

    fun save(setup: HouseholdSetup): Boolean {
        if (!validateHouseholdSetup(setup)) return false
        return preferences.edit().putString("household", encodeLocalHousehold(setup)).commit()
    }
}

internal fun encodeLocalHousehold(setup: HouseholdSetup): String = JSONObject()
    .put("homeName", setup.homeName.trim())
    .put("members", JSONArray(setup.members))
    .put("defaultMember", setup.defaultMember)
    .put("templates", JSONArray(setup.selectedTemplateIds))
    .toString()

internal fun decodeLocalHousehold(stored: String): HouseholdSetup? {
    val json = JSONObject(stored)
    val members = json.getJSONArray("members")
    val templates = json.getJSONArray("templates")
    return HouseholdSetup(
        homeName = json.getString("homeName"),
        members = List(members.length(), members::getString),
        defaultMember = json.getString("defaultMember"),
        selectedTemplateIds = List(templates.length(), templates::getString)
    ).takeIf(::validateHouseholdSetup)
}
