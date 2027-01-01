package app.shkriuss.buildlogic

import java.io.ByteArrayInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document

/**
 * Shows that rule 4 of the APK rules check
 * ([CheckApkRulesTask.permissionProblems]) passes an app's merged manifest
 * that requests only the permissions on that app's allow list, and fails,
 * naming the permission, for every other permission: one that is not on
 * the list, one of another app's list, and one declared rather than
 * requested. A tag with a namespace prefix counts as that tag, as it does
 * for Android. The owner asked for the per-app allow list in step 2.4, with
 * the three permissions of core/notify for Water, and in step 2.5 for the
 * two of core/security, and for Sync, with the network and the two
 * permissions that JobScheduler needs.
 *
 * Also shows that no app gets the permissions of another one through a
 * shared user ID ([CheckApkRulesTask.sharedUserProblems]). The owner asked
 * for that rule too.
 */
class PermissionAllowListTest {
    /** Water's allow list. Written out here, so a longer list in the check fails a test. */
    private val water = listOf(
        "android.permission.POST_NOTIFICATIONS",
        "android.permission.USE_EXACT_ALARM",
        "android.permission.RECEIVE_BOOT_COMPLETED",
        "android.permission.USE_BIOMETRIC",
        "android.permission.HIDE_OVERLAY_WINDOWS",
    )

    /** Reminders' allow list: the same five as Water's (docs/apps/reminders/spec.md, "Permissions"). */
    private val reminders = water

    /** Tasks' allow list: the same five as Water's (docs/apps/tasks/spec.md, "As in Water and Reminders", permissions). */
    private val tasks = water

    /** Notes' allow list: the two of core/security only (docs/apps/notes/spec.md, "Permissions"). */
    private val notes = listOf(
        "android.permission.USE_BIOMETRIC",
        "android.permission.HIDE_OVERLAY_WINDOWS",
    )

    /** Budget's allow list: the two of core/security only (docs/apps/budget/spec.md, "Permissions"). */
    private val budget = listOf(
        "android.permission.USE_BIOMETRIC",
        "android.permission.HIDE_OVERLAY_WINDOWS",
    )

    /** Meals' allow list: the two of core/security only (docs/apps/meals/spec.md, "Permissions"). */
    private val meals = listOf(
        "android.permission.USE_BIOMETRIC",
        "android.permission.HIDE_OVERLAY_WINDOWS",
    )

    /** Calendar's allow list: the same five as Water's (docs/apps/calendar/spec.md, "Permissions"). */
    private val calendar = water

    /** Trades' allow list: the two of core/security only (docs/apps/trades/spec.md, "Permissions"). */
    private val trades = listOf(
        "android.permission.USE_BIOMETRIC",
        "android.permission.HIDE_OVERLAY_WINDOWS",
    )

    /** Shelf's allow list: the two of core/security only (docs/apps/shelf/spec.md, "Permissions"). */
    private val shelf = listOf(
        "android.permission.USE_BIOMETRIC",
        "android.permission.HIDE_OVERLAY_WINDOWS",
    )

    /** Repairs' allow list: the same five as Water's (docs/apps/repairs/spec.md, "Permissions"). */
    private val repairs = water

    /** Drive's allow list: the two of core/security only (docs/apps/drive/spec.md, "Permissions"). */
    private val drive = listOf(
        "android.permission.USE_BIOMETRIC",
        "android.permission.HIDE_OVERLAY_WINDOWS",
    )

    /** Photos' allow list: the same two as Drive's (docs/apps/photos/spec.md, "Permissions"). */
    private val photos = drive

    /** Sync's allow list: the network, and the two that JobScheduler needs (docs/apps/sync/spec.md, "Permissions"). */
    private val sync = listOf(
        "android.permission.INTERNET",
        "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.RECEIVE_BOOT_COMPLETED",
    )

    /** A merged manifest with one element per entry of [tags]: the tag and its `android:name`. */
    private fun manifest(vararg tags: Pair<String, String>): Document = manifestWith("", *tags)

    /** The same, with [attributes] on `<manifest>`. */
    private fun manifestWith(attributes: String, vararg tags: Pair<String, String>): Document {
        val body = tags.joinToString("\n") { (tag, name) -> """    <$tag android:name="$name" />""" }
        val xml = """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android" package="app.shkriuss.test" $attributes>
            $body
                <application />
            </manifest>
        """.trimIndent()
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        return factory.newDocumentBuilder().parse(ByteArrayInputStream(xml.toByteArray()))
    }

    private fun requests(vararg names: String) = manifest(*names.map { "uses-permission" to it }.toTypedArray())

    private fun assertOneProblem(expected: String, problems: List<String>) {
        assertEquals("expected one problem with \"$expected\", found $problems", 1, problems.size)
        assertTrue("expected \"$expected\" in ${problems.single()}", expected in problems.single())
    }

    @Test
    fun theCheckKnowsTheAllowListsOfWaterRemindersTasksNotesBudgetMealsCalendarTradesShelfRepairsDrivePhotosAndSyncAndNoOther() {
        assertEquals(
            mapOf(
                "water" to water.toSet(),
                "reminders" to reminders.toSet(),
                "tasks" to tasks.toSet(),
                "notes" to notes.toSet(),
                "budget" to budget.toSet(),
                "meals" to meals.toSet(),
                "calendar" to calendar.toSet(),
                "trades" to trades.toSet(),
                "shelf" to shelf.toSet(),
                "repairs" to repairs.toSet(),
                "drive" to drive.toSet(),
                "photos" to photos.toSet(),
                "sync" to sync.toSet(),
            ),
            CheckApkRulesTask.ALLOWED_PERMISSIONS,
        )
    }

    @Test
    fun watersFivePermissionsPass() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(requests(*water.toTypedArray()), "water"))
    }

    @Test
    fun remindersFivePermissionsPass() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(requests(*reminders.toTypedArray()), "reminders"))
    }

    @Test
    fun theNetworkPermissionFailsInReminders() = assertOneProblem(
        "android.permission.INTERNET in the manifest (rule 4: not on the allow list of reminders)",
        CheckApkRulesTask.permissionProblems(requests(*(reminders + "android.permission.INTERNET").toTypedArray()), "reminders"),
    )

    @Test
    fun tasksFivePermissionsPass() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(requests(*tasks.toTypedArray()), "tasks"))
    }

    @Test
    fun theNetworkPermissionFailsInTasks() = assertOneProblem(
        "android.permission.INTERNET in the manifest (rule 4: not on the allow list of tasks)",
        CheckApkRulesTask.permissionProblems(requests(*(tasks + "android.permission.INTERNET").toTypedArray()), "tasks"),
    )

    @Test
    fun notesTwoPermissionsPass() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(requests(*notes.toTypedArray()), "notes"))
    }

    @Test
    fun thePermissionsOfRemindersAndTheNetworkFailInNotes() {
        listOf(
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.USE_EXACT_ALARM",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.INTERNET",
        ).forEach { name ->
            assertOneProblem(
                "$name in the manifest (rule 4: not on the allow list of notes)",
                CheckApkRulesTask.permissionProblems(requests(*(notes + name).toTypedArray()), "notes"),
            )
        }
    }

    @Test
    fun budgetsTwoPermissionsPass() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(requests(*budget.toTypedArray()), "budget"))
    }

    @Test
    fun thePermissionsOfRemindersAndTheNetworkFailInBudget() {
        listOf(
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.USE_EXACT_ALARM",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.INTERNET",
        ).forEach { name ->
            assertOneProblem(
                "$name in the manifest (rule 4: not on the allow list of budget)",
                CheckApkRulesTask.permissionProblems(requests(*(budget + name).toTypedArray()), "budget"),
            )
        }
    }

    @Test
    fun mealsTwoPermissionsPass() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(requests(*meals.toTypedArray()), "meals"))
    }

    @Test
    fun thePermissionsOfRemindersTheCameraAndTheNetworkFailInMeals() {
        listOf(
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.USE_EXACT_ALARM",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.CAMERA",
            "android.permission.INTERNET",
        ).forEach { name ->
            assertOneProblem(
                "$name in the manifest (rule 4: not on the allow list of meals)",
                CheckApkRulesTask.permissionProblems(requests(*(meals + name).toTypedArray()), "meals"),
            )
        }
    }

    @Test
    fun calendarsFivePermissionsPass() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(requests(*calendar.toTypedArray()), "calendar"))
    }

    @Test
    fun theNetworkAndAndroidsOwnCalendarFailInCalendar() {
        listOf("android.permission.INTERNET", "android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR").forEach { name ->
            assertOneProblem(
                "$name in the manifest (rule 4: not on the allow list of calendar)",
                CheckApkRulesTask.permissionProblems(requests(*(calendar + name).toTypedArray()), "calendar"),
            )
        }
    }

    @Test
    fun tradesTwoPermissionsPass() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(requests(*trades.toTypedArray()), "trades"))
    }

    @Test
    fun thePermissionsOfRemindersAndTheNetworkFailInTrades() {
        listOf(
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.USE_EXACT_ALARM",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.INTERNET",
        ).forEach { name ->
            assertOneProblem(
                "$name in the manifest (rule 4: not on the allow list of trades)",
                CheckApkRulesTask.permissionProblems(requests(*(trades + name).toTypedArray()), "trades"),
            )
        }
    }

    @Test
    fun shelfsTwoPermissionsPass() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(requests(*shelf.toTypedArray()), "shelf"))
    }

    @Test
    fun thePermissionsOfRemindersTheCameraAndTheNetworkFailInShelf() {
        listOf(
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.USE_EXACT_ALARM",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.CAMERA",
            "android.permission.INTERNET",
        ).forEach { name ->
            assertOneProblem(
                "$name in the manifest (rule 4: not on the allow list of shelf)",
                CheckApkRulesTask.permissionProblems(requests(*(shelf + name).toTypedArray()), "shelf"),
            )
        }
    }

    @Test
    fun repairsFivePermissionsPass() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(requests(*repairs.toTypedArray()), "repairs"))
    }

    @Test
    fun theCameraAndTheNetworkFailInRepairs() {
        listOf("android.permission.CAMERA", "android.permission.INTERNET").forEach { name ->
            assertOneProblem(
                "$name in the manifest (rule 4: not on the allow list of repairs)",
                CheckApkRulesTask.permissionProblems(requests(*(repairs + name).toTypedArray()), "repairs"),
            )
        }
    }

    @Test
    fun drivesTwoPermissionsPass() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(requests(*drive.toTypedArray()), "drive"))
    }

    @Test
    fun thePermissionsOfRemindersTheStorageTheCameraAndTheNetworkFailInDrive() {
        listOf(
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.USE_EXACT_ALARM",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.MANAGE_EXTERNAL_STORAGE",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.CAMERA",
            "android.permission.INTERNET",
        ).forEach { name ->
            assertOneProblem(
                "$name in the manifest (rule 4: not on the allow list of drive)",
                CheckApkRulesTask.permissionProblems(requests(*(drive + name).toTypedArray()), "drive"),
            )
        }
    }

    @Test
    fun photosTwoPermissionsPass() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(requests(*photos.toTypedArray()), "photos"))
    }

    @Test
    fun theGalleryThePlaceTheCameraTheStorageAndTheNetworkFailInPhotos() {
        listOf(
            "android.permission.READ_MEDIA_IMAGES",
            "android.permission.READ_MEDIA_VIDEO",
            "android.permission.READ_MEDIA_VISUAL_USER_SELECTED",
            "android.permission.ACCESS_MEDIA_LOCATION",
            "android.permission.CAMERA",
            "android.permission.MANAGE_EXTERNAL_STORAGE",
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.INTERNET",
        ).forEach { name ->
            assertOneProblem(
                "$name in the manifest (rule 4: not on the allow list of photos)",
                CheckApkRulesTask.permissionProblems(requests(*(photos + name).toTypedArray()), "photos"),
            )
        }
    }

    @Test
    fun syncsThreePermissionsPass() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(requests(*sync.toTypedArray()), "sync"))
    }

    @Test
    fun thePermissionsOfTheDataAppsAWakeLockAndForegroundWorkFailInSync() {
        listOf(
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.USE_EXACT_ALARM",
            "android.permission.USE_BIOMETRIC",
            "android.permission.HIDE_OVERLAY_WINDOWS",
            "android.permission.WAKE_LOCK",
            "android.permission.FOREGROUND_SERVICE",
        ).forEach { name ->
            assertOneProblem(
                "$name in the manifest (rule 4: not on the allow list of sync)",
                CheckApkRulesTask.permissionProblems(requests(*(sync + name).toTypedArray()), "sync"),
            )
        }
    }

    @Test
    fun aManifestWithNoPermissionPassesForEveryApp() {
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(manifest(), "water"))
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(manifest(), "catalog"))
    }

    @Test
    fun theNetworkPermissionFailsInWater() = assertOneProblem(
        "android.permission.INTERNET in the manifest (rule 4: not on the allow list of water)",
        CheckApkRulesTask.permissionProblems(requests(*(water + "android.permission.INTERNET").toTypedArray()), "water"),
    )

    @Test
    fun anyOtherPermissionFailsInWater() {
        listOf(
            "android.permission.SCHEDULE_EXACT_ALARM",
            "android.permission.USE_FINGERPRINT",
            "android.permission.SYSTEM_ALERT_WINDOW",
            "app.shkriuss.water.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
        ).forEach { name ->
            assertOneProblem("<uses-permission> $name", CheckApkRulesTask.permissionProblems(requests(name), "water"))
        }
    }

    @Test
    fun everyPermissionFailsInAnAppWithNoAllowList() {
        (water + "android.permission.INTERNET").forEach { name ->
            assertOneProblem("<uses-permission> $name in the manifest (rule 4: no permissions)", CheckApkRulesTask.permissionProblems(requests(name), "catalog"))
        }
    }

    @Test
    fun watersPermissionsAreNotAllowedInAnotherApp() {
        val problems = CheckApkRulesTask.permissionProblems(requests(*water.toTypedArray()), "catalog")
        assertEquals(water.map { "<uses-permission> $it in the manifest (rule 4: no permissions)" }, problems)
    }

    @Test
    fun anAllowedNameFailsWhenItIsDeclaredOrRequestedAnyOtherWay() {
        listOf("permission", "uses-permission-sdk-23", "permission-group", "permission-tree").forEach { tag ->
            val name = water.first()
            assertOneProblem(
                "<$tag> $name in the manifest (rule 4: not on the allow list of water)",
                CheckApkRulesTask.permissionProblems(manifest(tag to name), "water"),
            )
        }
    }

    @Test
    fun aPermissionTagWithANamespacePrefixCountsAsThatTag() {
        // aapt2 keeps an element's name apart from its namespace, and Android reads only the name,
        // so this requests the network as <uses-permission> does (hard rule 4).
        val requested = "x:uses-permission xmlns:x=\"urn:example\""
        assertOneProblem(
            "<uses-permission> android.permission.INTERNET in the manifest (rule 4: not on the allow list of notes)",
            CheckApkRulesTask.permissionProblems(manifest(requested to "android.permission.INTERNET"), "notes"),
        )
        assertOneProblem(
            "<permission> app.shkriuss.notes.OWN in the manifest (rule 4: not on the allow list of notes)",
            CheckApkRulesTask.permissionProblems(manifest("x:permission xmlns:x=\"urn:example\"" to "app.shkriuss.notes.OWN"), "notes"),
        )
        // An allowed permission with a prefix is still allowed.
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(manifest(requested to notes.first()), "notes"))
    }

    @Test
    fun aSharedUserIdFailsAlsoWhereEveryPermissionIsAllowed() {
        // Through the list of rules the task runs on every merged manifest, not the rule alone.
        val shared = manifestWith("android:sharedUserId=\"app.shkriuss.suite\"", *notes.map { "uses-permission" to it }.toTypedArray())
        assertEquals(emptyList<String>(), CheckApkRulesTask.permissionProblems(shared, "notes"))
        assertOneProblem(
            "android:sharedUserId in the manifest (rule 4: an app shares its files and permissions with no other app)",
            CheckApkRulesTask.manifestRuleProblems(shared, "notes"),
        )
    }

    @Test
    fun aSharedUserIdFailsHoweverItIsWritten() {
        mapOf(
            "android:sharedUserId=\"\"" to listOf("sharedUserId"),
            // Android gives such an app the shared user on versions up to that one.
            "android:sharedUserId=\"app.shkriuss.suite\" android:sharedUserMaxSdkVersion=\"32\"" to
                listOf("sharedUserId", "sharedUserMaxSdkVersion"),
            "android:sharedUserMaxSdkVersion=\"32\"" to listOf("sharedUserMaxSdkVersion"),
            // The same attributes under another prefix, and in aapt2's namespace for private resources.
            "xmlns:x=\"http://schemas.android.com/apk/res/android\" x:sharedUserId=\"app.shkriuss.suite\"" to listOf("sharedUserId"),
            "xmlns:x=\"http://schemas.android.com/apk/prv/res/android\" x:sharedUserId=\"app.shkriuss.suite\"" to listOf("sharedUserId"),
        ).forEach { (attributes, names) ->
            val found = CheckApkRulesTask.sharedUserProblems(manifestWith(attributes))
            assertEquals(attributes, names.map { "android:$it" }, found.map { it.substringBefore(' ') })
        }
    }

    @Test
    fun aManifestWithNoSharedUserIdPasses() {
        // Other attributes of <manifest>, and an entry whose name only looks like one, do not count.
        val plain = manifestWith("android:versionCode=\"1\" android:installLocation=\"internalOnly\"", "meta-data" to "sharedUserId")
        assertEquals(emptyList<String>(), CheckApkRulesTask.sharedUserProblems(plain))
        assertEquals(emptyList<String>(), CheckApkRulesTask.manifestRuleProblems(plain, "notes"))
    }
}
