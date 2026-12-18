package com.hexis.bi.data.user

import android.content.Context
import com.google.firebase.auth.FirebaseUser
import com.hexis.bi.utils.detectCountry

fun newUserProfile(
    context: Context,
    uid: String,
    firstName: String,
    lastName: String,
    email: String,
    imageUrl: String? = null,
): UserProfile = UserProfile(
    uid = uid,
    firstName = firstName,
    lastName = lastName,
    email = email,
    imageUrl = imageUrl,
    country = detectCountry(context),
)

fun FirebaseUser.toNewProfile(context: Context): UserProfile = newUserProfile(
    context = context,
    uid = uid,
    firstName = displayName?.substringBefore(" ").orEmpty(),
    lastName = displayName?.substringAfter(" ", "").orEmpty(),
    email = email.orEmpty(),
    imageUrl = photoUrl?.toString(),
)
