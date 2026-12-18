package com.lisekmovie.android.data

import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.size.Dimension
import okhttp3.HttpUrl

/** Match only plain media artwork on the active server, never signed URLs or local files. */
internal fun ClientHello.variantFor(base: HttpUrl, url: String, width: Int, height: Int): String? {
    if ("image_variants" !in features || imageVariants.isEmpty() || width <= 0 || height <= 0) return null
    val prefix = base.toString().trimEnd('/') + "/api/media/"
    if (!url.startsWith(prefix) || '?' in url || '#' in url) return null
    val path = url.removePrefix(prefix)
    if (path.indexOf('/') <= 0) return null
    val required = when (path.substringAfter('/')) {
        "poster" -> maxOf(width, (height * 2 + 2) / 3)
        "backdrop", "thumb" -> maxOf(width, (height * 16 + 8) / 9)
        else -> return null
    }
    val step = imageVariants.filter { it >= required }.minOrNull() ?: return null
    return "$url?w=$step"
}

/** Change the model before Coil computes memory and disk keys. */
internal class ImageVariantInterceptor(private val api: () -> ApiClient) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String ?: return chain.proceed()
        val width = (chain.size.width as? Dimension.Pixels)?.px ?: return chain.proceed()
        val height = (chain.size.height as? Dimension.Pixels)?.px ?: return chain.proceed()
        val variant = api().imageVariant(url, width, height) ?: return chain.proceed()
        val request = chain.request.newBuilder().data(variant).build()
        val result = chain.withRequest(request).proceed()
        return if (result is ErrorResult) chain.proceed() else result
    }
}
