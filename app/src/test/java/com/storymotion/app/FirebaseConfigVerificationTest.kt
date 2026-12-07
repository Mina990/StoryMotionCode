package com.storymotion.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.provider.FirebaseInitProvider
import com.storymotion.app.data.remote.AuthRepository
import com.storymotion.app.data.remote.StoryRepository
import com.storymotion.app.data.remote.UserDataRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FirebaseConfigVerificationTest {

    @Test
    fun `merged manifest registers FirebaseInitProvider with app authority`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("com.storymotion.app", context.packageName)

        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_PROVIDERS.toLong())
        )
        val providers = packageInfo.providers.orEmpty()
        val initProvider = providers.firstOrNull {
            it.name == FirebaseInitProvider::class.java.name
        }
        assertNotNull("Merged manifest must include FirebaseInitProvider", initProvider)
        assertEquals("com.storymotion.app.firebaseinitprovider", initProvider!!.authority)
    }

    @Test
    fun `firebase applet config keeps expected named firestore database id`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(
            "ai-studio-android-storymot-65b8753a-4916-4fea-ac52-592a6599b2c3",
            context.getString(R.string.firestore_database_id)
        )
    }

    @SuppressLint("DiscouragedApi")
    @Test
    fun `valid google services config initializes default FirebaseApp before AuthRepository and named Firestore`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val googleAppIdRes = context.resources.getIdentifier("google_app_id", "string", context.packageName)
        assumeTrue(
            "Skipping generated Firebase resource check when running configuration-free unit test mode",
            googleAppIdRes != 0
        )

        val apiKeyRes = context.resources.getIdentifier("google_api_key", "string", context.packageName)
        val projectIdRes = context.resources.getIdentifier("project_id", "string", context.packageName)
        val webClientRes = context.resources.getIdentifier("default_web_client_id", "string", context.packageName)

        assertTrue("google_api_key must be generated", apiKeyRes != 0)
        assertTrue("project_id must be generated", projectIdRes != 0)
        assertTrue("default_web_client_id must be generated", webClientRes != 0)
        assertEquals("storymotion-1d8cb", context.getString(projectIdRes))
        assertFalse(context.getString(googleAppIdRes).isBlank())
        assertFalse(context.getString(apiKeyRes).isBlank())
        assertFalse(context.getString(webClientRes).isBlank())

        if (FirebaseApp.getApps(context).isEmpty()) {
            Robolectric.buildContentProvider(FirebaseInitProvider::class.java).create()
        }

        val defaultApp = FirebaseApp.getInstance()
        assertEquals("storymotion-1d8cb", defaultApp.options.projectId)
        assertEquals(context.getString(googleAppIdRes), defaultApp.options.applicationId)

        val authRepo = AuthRepository { Firebase.auth }
        assertNull(authRepo.currentUser())
        val resolvedClientId = authRepo.resolveWebClientId(context)
        assertNotNull("resolveWebClientId should resolve generated default_web_client_id", resolvedClientId)
        assertEquals(context.getString(webClientRes), resolvedClientId)

        val dbId = context.getString(R.string.firestore_database_id)
        val firestore = FirebaseFirestore.getInstance(dbId)
        assertEquals("storymotion-1d8cb", firestore.app.options.projectId)

        val userDataRepository = UserDataRepository(context)
        userDataRepository.close()
        StoryRepository(context)
    }
}
