package cn.edu.ubaa.api.local

import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.plus

internal class LocalCgyyApiException(
    rawMessage: String,
    val code: String,
    val status: HttpStatusCode,
) : Exception(rawMessage)
