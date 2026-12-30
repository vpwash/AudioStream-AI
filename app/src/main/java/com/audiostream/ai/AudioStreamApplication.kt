package com.audiostream.ai

import android.app.Application
import com.audiostream.ai.ai.WhisperModelManager
import com.audiostream.ai.data.AudioStreamRepository
import com.audiostream.ai.data.local.AppDatabase
import com.audiostream.ai.data.local.AppPreferences
import com.audiostream.ai.data.remote.NewPipeDownloader
import com.audiostream.ai.data.remote.PodcastRssParser
import com.audiostream.ai.data.remote.PodcastSearchApi
import com.audiostream.ai.data.remote.RssTranscriptFetcher
import com.audiostream.ai.data.remote.SponsorBlockApi
import com.audiostream.ai.data.remote.YouTubeRepository
import com.audiostream.ai.data.update.AppUpdateManager
import com.audiostream.ai.media.PlaybackEventBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import java.util.concurrent.TimeUnit

class AppContainer(application: Application) {
    val okHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    val database: AppDatabase = AppDatabase.getInstance(application)
    val preferences: AppPreferences = AppPreferences(application)
    val rssParser: PodcastRssParser = PodcastRssParser()
    val rssTranscriptFetcher: RssTranscriptFetcher = RssTranscriptFetcher(okHttpClient)
    val podcastSearchApi: PodcastSearchApi = PodcastSearchApi(okHttpClient)
    val sponsorBlockApi: SponsorBlockApi = SponsorBlockApi(okHttpClient)
    val youTubeRepository: YouTubeRepository = YouTubeRepository(okHttpClient = okHttpClient)
    val whisperModelManager: WhisperModelManager = WhisperModelManager(application, okHttpClient)
    val appUpdateManager: AppUpdateManager = AppUpdateManager(application, okHttpClient)
    val playbackEventBus: PlaybackEventBus = PlaybackEventBus()

    val repository: AudioStreamRepository = AudioStreamRepository(
        context = application,
        database = database,
        preferences = preferences,
        okHttpClient = okHttpClient,
        rssParser = rssParser,
        podcastSearchApi = podcastSearchApi,
        youTubeRepository = youTubeRepository,
        sponsorBlockApi = sponsorBlockApi
    )
}

class AudioStreamApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        NewPipe.init(NewPipeDownloader(container.okHttpClient))
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            container.repository.syncAutoDownloadSchedule()
            container.repository.enforceAllDeletionPolicies()
        }
    }
}
