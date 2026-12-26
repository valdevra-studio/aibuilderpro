package com.example.feature.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

data class AndroidAppIdea(
    val id: String,
    val title: String,
    val apiTag: String,
    val fullPrompt: String,
    val isAiGenerated: Boolean = false
)

/**
 * Endless catalog and JSON parser for native Android + real API starter app ideas.
 * Provides an instant offline curated feed plus safe parsing for live AI-generated batches.
 */
object AndroidAppIdeaCatalog {

    const val BATCH_SIZE: Int = 4

    private val jsonParser = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    val initialBatch: List<AndroidAppIdea> = listOf(
        AndroidAppIdea(
            id = "idea_001",
            title = "E-Commerce Android App",
            apiTag = "Fake Store API",
            fullPrompt = "Build a complete native Android e-commerce app in Kotlin and Jetpack Compose with Material 3 design using Fake Store API (https://fakestoreapi.com/) via Retrofit, product catalog with category filters and search, product details, shopping cart, checkout flow, Room offline favorites/order history, ViewModel + StateFlow, and JUnit tests."
        ),
        AndroidAppIdea(
            id = "idea_002",
            title = "Offline Habit Tracker",
            apiTag = "Room + WorkManager",
            fullPrompt = "Build an offline-first native Android habit tracker app in Kotlin and Jetpack Compose with daily streaks, scheduled reminders via WorkManager, completion heatmap analytics using Compose Canvas, Room database persistence, dark/light Material 3 themes, and ViewModel unit tests."
        ),
        AndroidAppIdea(
            id = "idea_003",
            title = "Expense & Budget Manager",
            apiTag = "Frankfurter FX API",
            fullPrompt = "Build a native Android personal finance app in Kotlin and Jetpack Compose using Frankfurter currency exchange API (https://api.frankfurter.app/) via Retrofit for live multi-currency conversion, Room offline transaction ledger, category budgets, filter chips, monthly summary charts, and JUnit tests."
        ),
        AndroidAppIdea(
            id = "idea_004",
            title = "Weather & Daily Briefing",
            apiTag = "Open-Meteo API",
            fullPrompt = "Build a native Android weather app in Kotlin and Jetpack Compose using Open-Meteo HTTPS API (https://api.open-meteo.com/) via Retrofit with no API key required, Room offline forecast cache, hourly and 7-day forecast cards, saved cities search, pull-to-refresh, and unit tests."
        )
    )

    private val extendedCuratedPool: List<AndroidAppIdea> = listOf(
        AndroidAppIdea(
            id = "idea_005",
            title = "Book Library & Reading Log",
            apiTag = "Open Library API",
            fullPrompt = "Build a native Android reading tracker app in Kotlin and Jetpack Compose using Open Library API (https://openlibrary.org/) via Retrofit to search books, covers, and authors, save Reading/Finished/Wishlist shelves in Room, track page progress and notes, and include clean MVVM + unit tests."
        ),
        AndroidAppIdea(
            id = "idea_006",
            title = "Recipe Finder & Meal Planner",
            apiTag = "TheMealDB API",
            fullPrompt = "Build a native Android cooking app in Kotlin and Jetpack Compose using TheMealDB API (https://www.themealdb.com/api/json/v1/1/) via Retrofit for recipe search by ingredient or category, step-by-step cooking view, Room weekly meal planner and shopping checklist, and Material 3 UI."
        ),
        AndroidAppIdea(
            id = "idea_007",
            title = "Tech News Reader",
            apiTag = "Hacker News API",
            fullPrompt = "Build a native Android developer news reader in Kotlin and Jetpack Compose using the official Hacker News Firebase API (https://hacker-news.firebaseio.com/v0/) via Retrofit for top, new, and ask stories, nested comment threads, Room offline bookmarks, search filter, and unit tests."
        ),
        AndroidAppIdea(
            id = "idea_008",
            title = "World Atlas & Country Guide",
            apiTag = "REST Countries API",
            fullPrompt = "Build a native Android geography explorer app in Kotlin and Jetpack Compose using REST Countries API (https://restcountries.com/v3.1/) via Retrofit with region filters, flags, capitals, currencies, languages, offline Room favorites, quiz mini-game, and Material 3 adaptive layout."
        ),
        AndroidAppIdea(
            id = "idea_009",
            title = "Crypto Portfolio Watchlist",
            apiTag = "CoinGecko API",
            fullPrompt = "Build a native Android crypto market tracker in Kotlin and Jetpack Compose using CoinGecko public HTTPS API (https://api.coingecko.com/api/v3/) via Retrofit for live prices, 24h deltas, historical sparkline charts on Canvas, Room watchlist holdings, price alerts UI, and offline cache."
        ),
        AndroidAppIdea(
            id = "idea_010",
            title = "Earthquake Live Monitor",
            apiTag = "USGS Earthquake API",
            fullPrompt = "Build a native Android seismic monitor app in Kotlin and Jetpack Compose using USGS Earthquake GeoJSON API (https://earthquake.usgs.gov/earthquakes/feed/v1.0/) via Retrofit with magnitude filter chips, severity badges, event detail screen, Room saved history, WorkManager background sync, and tests."
        ),
        AndroidAppIdea(
            id = "idea_011",
            title = "Podcast & Audio Player",
            apiTag = "iTunes Search API",
            fullPrompt = "Build a native Android podcast app in Kotlin and Jetpack Compose using iTunes Search API (https://itunes.apple.com/search) via Retrofit to discover shows and episodes, queue downloads/bookmarks in Room, playback state bar with Media3 ExoPlayer integration, sleep timer, and Material 3 UI."
        ),
        AndroidAppIdea(
            id = "idea_012",
            title = "GitHub Repo Explorer",
            apiTag = "GitHub REST API",
            fullPrompt = "Build a native Android developer companion app in Kotlin and Jetpack Compose using GitHub REST API (https://api.github.com/) via Retrofit to search repositories, inspect stars, languages, releases, and README preview, bookmark repos in Room, and handle rate limits gracefully."
        ),
        AndroidAppIdea(
            id = "idea_013",
            title = "Dictionary & Flashcards",
            apiTag = "Free Dictionary API",
            fullPrompt = "Build a native Android vocabulary trainer in Kotlin and Jetpack Compose using Free Dictionary API (https://api.dictionaryapi.dev/api/v2/entries/en/) via Retrofit for definitions, phonetics, and examples, Room spaced-repetition flashcards, daily review streak, and JUnit tests."
        ),
        AndroidAppIdea(
            id = "idea_014",
            title = "TV Series Watchlist",
            apiTag = "TVMaze API",
            fullPrompt = "Build a native Android TV tracker in Kotlin and Jetpack Compose using TVMaze API (https://api.tvmaze.com/) via Retrofit to search shows, browse seasons and episode guides, track watched progress in Room, upcoming air-date calendar, and Material 3 cards."
        ),
        AndroidAppIdea(
            id = "idea_015",
            title = "Public Holidays Planner",
            apiTag = "Nager.Date API",
            fullPrompt = "Build a native Android holiday & PTO planner in Kotlin and Jetpack Compose using Nager.Date API (https://date.nager.at/api/v3/) via Retrofit for country-specific public holidays, long-weekend detector, Room saved travel notes, countdown cards, and unit tests."
        ),
        AndroidAppIdea(
            id = "idea_016",
            title = "Trivia Quiz Arena",
            apiTag = "Open Trivia DB API",
            fullPrompt = "Build a native Android quiz game in Kotlin and Jetpack Compose using Open Trivia DB API (https://opentdb.com/api.php) via Retrofit with category and difficulty pickers, animated countdown timer, Room leaderboard and score history, streak multiplier, and sound-free haptic feedback."
        ),
        AndroidAppIdea(
            id = "idea_017",
            title = "Art Museum Gallery",
            apiTag = "Art Institute API",
            fullPrompt = "Build a native Android fine art gallery app in Kotlin and Jetpack Compose using Art Institute of Chicago API (https://api.artic.edu/api/v1/) via Retrofit with paginated artworks grid, zoomable detail screen, artist metadata, Room curated collections, and offline caching."
        ),
        AndroidAppIdea(
            id = "idea_018",
            title = "Space Daily Explorer",
            apiTag = "NASA Open API",
            fullPrompt = "Build a native Android astronomy app in Kotlin and Jetpack Compose using NASA Open APIs (https://api.nasa.gov/ with DEMO_KEY fallback) via Retrofit for Astronomy Picture of the Day archive, Mars Rover photo gallery, Room offline favorites, and date picker navigation."
        ),
        AndroidAppIdea(
            id = "idea_019",
            title = "Air Quality Companion",
            apiTag = "Open-Meteo AQI API",
            fullPrompt = "Build a native Android air quality app in Kotlin and Jetpack Compose using Open-Meteo Air Quality API (https://air-quality-api.open-meteo.com/v1/) via Retrofit with PM2.5, PM10, UV, and ozone gauges on Canvas, health guidance cards, Room saved locations, and hourly trend chart."
        ),
        AndroidAppIdea(
            id = "idea_020",
            title = "University Finder",
            apiTag = "Hipolabs API",
            fullPrompt = "Build a native Android college discovery app in Kotlin and Jetpack Compose using Hipolabs Universities API (http://universities.hipolabs.com/ note: proxy or HTTPS mirror recommended, or bundle offline fallback JSON) with country/name filters, Room shortlist comparison notes, and application checklist."
        ),
        AndroidAppIdea(
            id = "idea_021",
            title = "Cocktail & Drink Studio",
            apiTag = "TheCocktailDB API",
            fullPrompt = "Build a native Android mixology guide in Kotlin and Jetpack Compose using TheCocktailDB API (https://www.thecocktaildb.com/api/json/v1/1/) via Retrofit for ingredient search, non-alcoholic toggle, measurement converter, Room home bar inventory, and Material 3 detail sheets."
        ),
        AndroidAppIdea(
            id = "idea_022",
            title = "Wikipedia Daily Digest",
            apiTag = "Wikimedia REST API",
            fullPrompt = "Build a native Android knowledge reader in Kotlin and Jetpack Compose using Wikimedia REST API (https://en.wikipedia.org/api/rest_v1/) via Retrofit for On This Day events, featured articles, random learning cards, Room reading list cache, and clean typography."
        ),
        AndroidAppIdea(
            id = "idea_023",
            title = "Music Discography Guide",
            apiTag = "MusicBrainz API",
            fullPrompt = "Build a native Android music catalog app in Kotlin and Jetpack Compose using MusicBrainz HTTPS API (https://musicbrainz.org/ws/2/) via Retrofit to search artists, albums, and tracklists with proper User-Agent header, Room vinyl/CD collection tracker, and wishlist."
        ),
        AndroidAppIdea(
            id = "idea_024",
            title = "Anime & Manga Tracker",
            apiTag = "Jikan (MAL) API",
            fullPrompt = "Build a native Android anime tracker in Kotlin and Jetpack Compose using Jikan v4 API (https://api.jikan.moe/v4/) via Retrofit for seasonal releases, top rankings, episode search, Room Watching/Plan-to-Watch shelves, ratings, and offline caching."
        ),
        AndroidAppIdea(
            id = "idea_025",
            title = "Postal Code & Address Lookup",
            apiTag = "Zippopotam API",
            fullPrompt = "Build a native Android postal lookup utility in Kotlin and Jetpack Compose using Zippopotam HTTPS API (https://api.zippopotam.us/) via Retrofit with multi-country ZIP validation, city/region coordinates, Room recent lookup history, and copy/share actions."
        ),
        AndroidAppIdea(
            id = "idea_026",
            title = "Sunrise & Golden Hour",
            apiTag = "Sunrise-Sunset API",
            fullPrompt = "Build a native Android photography light planner in Kotlin and Jetpack Compose using Sunrise-Sunset HTTPS API (https://api.sunrise-sunset.org/) via Retrofit with golden/blue hour timeline on Canvas, Room saved shoot spots, date switcher, and reminder notifications."
        ),
        AndroidAppIdea(
            id = "idea_027",
            title = "Live Sports Scoreboard",
            apiTag = "TheSportsDB API",
            fullPrompt = "Build a native Android sports companion app in Kotlin and Jetpack Compose using TheSportsDB public API (https://www.thesportsdb.com/api/v1/json/3/) via Retrofit for leagues, team rosters, recent match results, Room favorite teams, and pull-to-refresh standings."
        ),
        AndroidAppIdea(
            id = "idea_028",
            title = "Local Field Notes & Journal",
            apiTag = "Room + CameraX",
            fullPrompt = "Build an offline-first native Android journal app in Kotlin and Jetpack Compose using Room full-text search, photo attachments via Android Photo Picker, mood tags, streak stats on Canvas, dark mode Material 3 design, and JSON export backup."
        )
    )

    private val endlessDomains = listOf(
        Triple("Fitness Workout Log", "Wger Exercise API", "https://wger.de/api/v2/"),
        Triple("Nutrition & Macro Coach", "Open Food Facts API", "https://world.openfoodfacts.org/api/v2/"),
        Triple("Transit Departure Board", "Open-Meteo + GTFS REST", "REST HTTPS endpoint with offline cache"),
        Triple("Package Delivery Tracker", "Carrier Webhook REST API", "HTTPS polling via WorkManager"),
        Triple("Coffee Brew Journal", "Sample Coffee HTTPS API", "https://api.sampleapis.com/coffee/hot"),
        Triple("Board Game Night Planner", "Open Trivia + Local Room", "Room sessions + scoring ledger"),
        Triple("Currency & Tip Splitter", "Frankfurter FX API", "https://api.frankfurter.app/"),
        Triple("Daily Quote & Focus Timer", "ZenQuotes HTTPS API", "https://zenquotes.io/api/"),
        Triple("Urban Plant Care Guide", "Perenual / Offline Room", "Room watering schedule + reminders"),
        Triple("Neighborhood Events Feed", "Open Data JSON REST API", "Retrofit HTTPS + WorkManager sync"),
        Triple("Astronomy Moon Phase", "Open-Meteo + Solar Calc", "Offline calculation + HTTPS weather"),
        Triple("Movie Night Picker", "TVMaze / TMDB REST API", "Retrofit HTTPS + Room watchlist")
    )

    private val endlessTwists = listOf(
        "with offline-first Room sync, pull-to-refresh, and Compose Canvas charts",
        "with Material 3 adaptive tablet list-detail layout, search filters, and dark mode",
        "with WorkManager periodic background refresh, notifications, and error recovery states",
        "with bookmarked favorites, CSV/JSON export, onboarding cards, and JUnit ViewModel tests"
    )

    /**
     * Returns the next [count] unique native Android app ideas not already present in [existingTitles].
     * Uses [extendedCuratedPool] first, then deterministically combines unique Android + API blueprints
     * so scrolling never runs out of fresh, build-ready prompts.
     */
    fun nextCuratedBatch(
        existingTitles: Set<String>,
        existingCount: Int,
        count: Int = BATCH_SIZE
    ): List<AndroidAppIdea> {
        val seen = existingTitles.map { it.trim().lowercase() }.toMutableSet()
        val picked = mutableListOf<AndroidAppIdea>()

        for (candidate in extendedCuratedPool) {
            if (picked.size >= count) break
            if (candidate.title.lowercase() !in seen) {
                picked.add(candidate)
                seen.add(candidate.title.lowercase())
            }
        }

        var cursor = existingCount + picked.size
        var attempts = 0
        while (picked.size < count && attempts < 200) {
            val (baseTitle, apiTag, apiEndpoint) = endlessDomains[cursor % endlessDomains.size]
            val twistIdx = (cursor / endlessDomains.size) % endlessTwists.size
            val twist = endlessTwists[twistIdx]
            val editionSuffix = if (cursor >= endlessDomains.size) " Pro" else ""
            val candidateTitle = "$baseTitle$editionSuffix".let { raw ->
                if (raw.lowercase() in seen) "$baseTitle #${cursor + 1}" else raw
            }
            if (candidateTitle.lowercase() !in seen) {
                val safeId = "idea_gen_${cursor + 1}"
                picked.add(
                    AndroidAppIdea(
                        id = safeId,
                        title = candidateTitle,
                        apiTag = apiTag,
                        fullPrompt = "Build a complete native Android $baseTitle app in Kotlin and Jetpack Compose using $apiTag ($apiEndpoint) via Retrofit, MVVM + StateFlow architecture, $twist."
                    )
                )
                seen.add(candidateTitle.lowercase())
            }
            cursor++
            attempts++
        }
        return picked
    }

    /**
     * Parses a live AI JSON response into validated, deduplicated native Android + API ideas.
     * Supports either a top-level JSON array or an object containing an "ideas" array.
     */
    fun parseAiIdeasJson(
        raw: String,
        existingTitles: Set<String>,
        seedIndex: Int
    ): List<AndroidAppIdea> {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val jsonSlice = when {
            cleaned.startsWith("{") && cleaned.contains("}") ->
                cleaned.substring(0, cleaned.lastIndexOf('}') + 1)
            cleaned.startsWith("[") && cleaned.contains("]") ->
                cleaned.substring(0, cleaned.lastIndexOf(']') + 1)
            cleaned.contains("[") && cleaned.contains("]") -> {
                val start = cleaned.indexOf('[')
                val end = cleaned.lastIndexOf(']')
                if (end > start) cleaned.substring(start, end + 1) else return emptyList()
            }
            else -> return emptyList()
        }

        val root = runCatching { jsonParser.parseToJsonElement(jsonSlice) }.getOrNull() ?: return emptyList()
        val arr: JsonArray = when (root) {
            is JsonArray -> root
            is JsonObject -> (root["ideas"] as? JsonArray) ?: return emptyList()
            else -> return emptyList()
        }

        val seen = existingTitles.map { it.trim().lowercase() }.toMutableSet()
        val results = mutableListOf<AndroidAppIdea>()
        arr.forEachIndexed { i, element ->
            val obj = element as? JsonObject ?: return@forEachIndexed
            val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().take(48)
            val apiTag = (obj["api"]?.jsonPrimitive?.contentOrNull
                ?: obj["apiTag"]?.jsonPrimitive?.contentOrNull)
                ?.trim().orEmpty().take(28)
                .ifBlank { "REST + Room" }
            val promptRaw = (obj["prompt"]?.jsonPrimitive?.contentOrNull
                ?: obj["fullPrompt"]?.jsonPrimitive?.contentOrNull)
                ?.trim().orEmpty()
            if (title.isBlank() || promptRaw.length < 30) return@forEachIndexed
            if (title.lowercase() in seen) return@forEachIndexed
            val enforcedPrompt = if ("android" in promptRaw.lowercase() && "kotlin" in promptRaw.lowercase()) {
                promptRaw
            } else {
                "Build a complete native Android app in Kotlin and Jetpack Compose with Material 3: $promptRaw"
            }
            results.add(
                AndroidAppIdea(
                    id = "idea_ai_${seedIndex}_$i",
                    title = title,
                    apiTag = apiTag,
                    fullPrompt = enforcedPrompt,
                    isAiGenerated = true
                )
            )
            seen.add(title.lowercase())
        }
        return results
    }
}
