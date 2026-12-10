package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit

class IpCameraClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun fetchSnapshot(
        url: String,
        username: String = "",
        password: String = ""
    ): Result<Bitmap> = withContext(Dispatchers.IO) {
        try {
            val trimmed = url.trim()
            require(trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
                "Enter a valid HTTP or HTTPS snapshot/MJPEG URL (e.g., http://192.168.1.50/shot.jpg)."
            }
            val requestBuilder = Request.Builder()
                .url(trimmed)
                .header("Accept", "image/jpeg,image/png,multipart/x-mixed-replace,*/*")
            if (username.isNotBlank()) {
                requestBuilder.header("Authorization", Credentials.basic(username.trim(), password))
            }

            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Camera returned HTTP ${response.code}: ${response.message}")
                    )
                }
                val body = response.body
                    ?: return@withContext Result.failure(IllegalStateException("Empty response body from camera."))
                val contentType = response.header("Content-Type").orEmpty().lowercase()

                val bitmap = if (contentType.contains("multipart/x-mixed-replace")) {
                    extractFirstMjpegFrame(body.byteStream())
                } else {
                    val bytes = body.bytes()
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }

                if (bitmap != null) {
                    Result.success(bitmap)
                } else {
                    Result.failure(
                        IllegalStateException("Could not decode JPEG/PNG frame from feed ($contentType).")
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun extractFirstMjpegFrame(stream: InputStream): Bitmap? {
        val output = ByteArrayOutputStream()
        var prev = -1
        var insideJpeg = false
        val maxBytes = 4 * 1024 * 1024 // 4MB safety cap
        var bytesRead = 0

        while (bytesRead < maxBytes) {
            val b = stream.read()
            if (b == -1) break
            bytesRead++

            if (!insideJpeg) {
                if (prev == 0xFF && b == 0xD8) {
                    insideJpeg = true
                    output.write(0xFF)
                    output.write(0xD8)
                }
            } else {
                output.write(b)
                if (prev == 0xFF && b == 0xD9) {
                    val data = output.toByteArray()
                    return BitmapFactory.decodeByteArray(data, 0, data.size)
                }
            }
            prev = b
        }
        return null
    }
}
