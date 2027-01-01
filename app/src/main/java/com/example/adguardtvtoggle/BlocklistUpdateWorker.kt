package com.example.adguardtvtoggle

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Periodically downloads and syncs fresh ad/tracker blocklists into [BlocklistDatabase]
 * every 24 hours over Wi-Fi (unmetered network), then updates [AdZeroVpnService]'s
 * active in-memory blocklist immediately.
 */
class BlocklistUpdateWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        AppLogger.init(applicationContext)
        AppLogger.log(TAG, "Starting blocklist sync (attempt ${runAttemptCount + 1})")

        return@withContext try {
            val domains = HashSet<String>(200_000)
            listOf(
                ADAWAY_HOSTS_URL,
                STEVENBLACK_HOSTS_URL,
                HAGEZI_PRO_HOSTS_URL,
                HAGEZI_NATIVE_ANDROID_URL,
                ADGUARD_VIDEO_FILTER_URL,
                ADGUARD_INDIAN_FILTER_URL,
                OISD_HOSTS_URL
            ).forEach { url ->
                try {
                    domains.addAll(downloadHostsDomains(url))
                } catch (e: Exception) {
                    AppLogger.warn(TAG, "Failed to sync $url: ${e.message}")
                }
            }
            if (domains.isEmpty()) {
                AppLogger.warn(TAG, "Downloaded blocklist was empty; retrying later.")
                return@withContext Result.retry()
            }

            val now = System.currentTimeMillis()
            val entities = domains.map { domain ->
                BlockedDomain(
                    domain = domain,
                    source = BlockedDomain.SOURCE_ADAWAY,
                    updatedAt = now
                )
            }

            val db = BlocklistDatabase.getInstance(applicationContext)
            db.blocklistDao().replaceSourceDomains(BlockedDomain.SOURCE_ADAWAY, entities)

            val allDomains = db.blocklistDao().getAllDomains().toHashSet()
            AdZeroVpnService.updateBlocklist(allDomains)
            AdZeroPreferences.setLastBlocklistSync(applicationContext, now)
            AdZeroPreferences.setBlocklistRuleCount(applicationContext, allDomains.size)

            AppLogger.log(
                TAG,
                "Blocklist sync complete: synced ${domains.size} AdAway rules (total active: ${allDomains.size})"
            )
            Result.success()
        } catch (e: Exception) {
            AppLogger.error(TAG, "Blocklist sync failed", e)
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
        }
    }

    private fun downloadHostsDomains(urlString: String): Set<String> {
        val result = HashSet<String>(10_000)
        val connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            requestMethod = "GET"
            setRequestProperty("User-Agent", "AdZero-Android/1.0")
        }

        try {
            val responseCode = connection.responseCode
            if (responseCode != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("HTTP $responseCode from $urlString")
            }

            BufferedReader(InputStreamReader(connection.inputStream, Charsets.UTF_8)).useLines { lines ->
                lines.forEach { rawLine ->
                    parseHostsLine(rawLine)?.let { domain ->
                        result.add(domain)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
        return result
    }

    companion object {
        private const val TAG = "BlocklistUpdateWorker"
        private const val UNIQUE_PERIODIC_WORK = "adzero_blocklist_periodic_sync"
        private const val UNIQUE_ONETIME_WORK = "adzero_blocklist_manual_sync"
        private const val ADAWAY_HOSTS_URL = "https://adaway.org/hosts.txt"
        private const val STEVENBLACK_HOSTS_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
        private const val HAGEZI_PRO_HOSTS_URL =
            "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/hosts/pro.txt"
        private const val HAGEZI_NATIVE_ANDROID_URL =
            "https://cdn.jsdelivr.net/gh/hagezi/dns-blocklists@latest/hosts/native.android.txt"
        private const val ADGUARD_INDIAN_FILTER_URL =
            "https://raw.githubusercontent.com/AdguardTeam/AdguardFilters/master/IndianFilter/sections/adservers.txt"
        private const val ADGUARD_VIDEO_FILTER_URL =
            "https://raw.githubusercontent.com/AdguardTeam/AdguardFilters/master/VideoFilter/sections/adservers.txt"
        private const val OISD_HOSTS_URL = "https://small.oisd.nl"
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_RETRIES = 3

        private val IGNORED_DOMAINS = setOf(
            "localhost",
            "localhost.localdomain",
            "local",
            "broadcasthost",
            "ip6-localhost",
            "ip6-loopback"
        )

        /**
         * Parses a hosts-file line (e.g. `127.0.0.1 ads.example.com` or `0.0.0.0 ads.example.com`)
         * or a plain domain line into a normalized lowercase domain name.
         */
        internal fun parseHostsLine(rawLine: String): String? {
            val withoutComment = rawLine.substringBefore('#').trim()
            if (withoutComment.isEmpty()) return null

            val parts = withoutComment.split(Regex("\\s+"))
            val candidate = when {
                parts.size >= 2 && (parts[0] == "0.0.0.0" || parts[0] == "127.0.0.1") -> parts[1]
                parts.size == 1 -> parts[0]
                else -> return null
            }.lowercase(Locale.US).trimEnd('.')

            if (candidate.isEmpty() || candidate in IGNORED_DOMAINS) return null
            if (!candidate.contains('.') || candidate.contains(':')) return null
            if (candidate.any { !it.isLetterOrDigit() && it != '.' && it != '-' }) return null
            return candidate
        }

        fun schedulePeriodicSync(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .build()

            val request = PeriodicWorkRequestBuilder<BlocklistUpdateWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
            AppLogger.log(TAG, "Scheduled 24h Wi-Fi blocklist sync")
        }

        fun triggerImmediateSync(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<BlocklistUpdateWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_ONETIME_WORK,
                ExistingWorkPolicy.REPLACE,
                request
            )
            AppLogger.log(TAG, "Triggered immediate blocklist sync")
        }
    }
}
