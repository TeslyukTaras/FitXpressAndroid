package com.hexis.bi.utils

import android.content.Context
import android.telephony.TelephonyManager
import java.util.Locale

fun detectCountry(context: Context): String? {
    val telephony = context.getSystemService(TelephonyManager::class.java)
    return listOf(telephony?.simCountryIso, telephony?.networkCountryIso, Locale.getDefault().country)
        .firstOrNull { it?.length == 2 }
        ?.uppercase(Locale.ROOT)
}
