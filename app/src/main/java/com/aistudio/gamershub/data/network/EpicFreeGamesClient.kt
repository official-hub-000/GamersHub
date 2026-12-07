package com.aistudio.gamershub.data.network

import com.aistudio.gamershub.data.model.FreeGamePromo
import org.json.JSONArray
import org.json.JSONObject

object EpicFreeGamesClient {
    private const val PROMOTIONS_URL =
        "https://store-site-backend-static-ipv4.ak.epicgames.com/freeGamesPromotions?locale=en-US&country=US&allowCountries=US"

    suspend fun fetchFreeGames(): Result<List<FreeGamePromo>> {
        return HttpClients.getString(PROMOTIONS_URL).mapCatching { body ->
            val root = JSONObject(body)
            val elements = root.optJSONObject("data")
                ?.optJSONObject("Catalog")
                ?.optJSONObject("searchStore")
                ?.optJSONArray("elements")
                ?: JSONArray()

            val results = mutableListOf<FreeGamePromo>()
            for (i in 0 until elements.length()) {
                val el = elements.optJSONObject(i) ?: continue
                val title = el.optString("title", "").trim()
                if (title.isEmpty()) continue

                val promos = el.optJSONObject("promotions") ?: continue
                val currentOffers = promos.optJSONArray("promotionalOffers")
                val upcomingOffers = promos.optJSONArray("upcomingPromotionalOffers")

                val currentOffer = extractZeroDiscountOffer(currentOffers)
                val upcomingOffer = extractZeroDiscountOffer(upcomingOffers)

                val chosenOffer = currentOffer ?: upcomingOffer ?: continue
                val isFreeNow = currentOffer != null

                val startDate = chosenOffer.optString("startDate", "").take(10)
                val endDate = chosenOffer.optString("endDate", "").take(10)
                val window = if (startDate.isNotEmpty() && endDate.isNotEmpty()) {
                    "$startDate -> $endDate"
                } else if (endDate.isNotEmpty()) {
                    "Until $endDate"
                } else {
                    if (isFreeNow) "Available Now" else "Upcoming"
                }

                val keyImages = el.optJSONArray("keyImages")
                val imageUrl = pickBestImage(keyImages)

                val slug = resolveSlug(el)
                val storeUrl = if (slug.isNotEmpty()) {
                    "https://store.epicgames.com/en-US/p/$slug"
                } else {
                    "https://store.epicgames.com/en-US/free-games"
                }

                val seller = el.optJSONObject("seller")?.optString("name", "") ?: "Epic Games"
                val fmtPrice = el.optJSONObject("price")
                    ?.optJSONObject("totalPrice")
                    ?.optJSONObject("fmtPrice")
                    ?.optString("originalPrice", "")
                    .orEmpty()

                results += FreeGamePromo(
                    id = el.optString("id", title),
                    title = title,
                    seller = seller,
                    description = el.optString("description", ""),
                    imageUrl = imageUrl,
                    storeUrl = storeUrl,
                    isFreeNow = isFreeNow,
                    dateWindowLabel = window,
                    originalPrice = fmtPrice
                )
            }
            results.sortedByDescending { it.isFreeNow }
        }
    }

    private fun extractZeroDiscountOffer(wrapperArray: JSONArray?): JSONObject? {
        if (wrapperArray == null) return null
        for (i in 0 until wrapperArray.length()) {
            val group = wrapperArray.optJSONObject(i) ?: continue
            val inner = group.optJSONArray("promotionalOffers") ?: continue
            for (j in 0 until inner.length()) {
                val offer = inner.optJSONObject(j) ?: continue
                val discount = offer.optJSONObject("discountSetting") ?: continue
                if (discount.optInt("discountPercentage", -1) == 0) {
                    return offer
                }
            }
        }
        return null
    }

    private fun pickBestImage(images: JSONArray?): String {
        if (images == null) return ""
        var fallback = ""
        val preferredTypes = listOf("OfferImageWide", "DieselStoreFrontWide", "Thumbnail", "OfferImageTall")
        val byType = mutableMapOf<String, String>()
        for (i in 0 until images.length()) {
            val img = images.optJSONObject(i) ?: continue
            val type = img.optString("type", "")
            val url = img.optString("url", "")
            if (url.isNotEmpty()) {
                if (fallback.isEmpty()) fallback = url
                byType[type] = url
            }
        }
        for (pref in preferredTypes) {
            byType[pref]?.let { return it }
        }
        return fallback
    }

    private fun resolveSlug(el: JSONObject): String {
        val mappings = el.optJSONObject("catalogNs")?.optJSONArray("mappings")
        if (mappings != null && mappings.length() > 0) {
            val first = mappings.optJSONObject(0)?.optString("pageSlug", "").orEmpty()
            if (first.isNotEmpty()) return first
        }
        return el.optString("productSlug", "").substringBefore("/")
    }
}
