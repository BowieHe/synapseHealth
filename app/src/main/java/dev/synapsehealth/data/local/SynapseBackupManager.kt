package dev.synapsehealth.data.local

import android.content.Context
import dev.synapsehealth.scale.api.ScaleUserProfile
import java.io.File
import java.time.Instant

class SynapseBackupManager(
    private val scaleStore: ScaleMeasurementStore,
    private val mergeScale: (List<StoredScaleMeasurement>) -> Int,
    private val syncStateStore: SyncStateStore,
    private val mergeSyncState: (List<SyncCursorRecord>, Map<Long, String>, List<SyncRunRecord>) -> Int,
    private val garminSummaryStore: GarminSummaryStore,
    private val readProfile: () -> ScaleUserProfile?,
    private val saveProfile: (ScaleUserProfile) -> Unit,
    private val readRemembered: () -> RememberedScaleDevice?,
    private val saveRemembered: (RememberedScaleDevice) -> Unit,
    private val readSelectedDriver: () -> String?,
    private val saveSelectedDriver: (String?) -> Unit,
    private val runInTransaction: (block: () -> BackupRestoreSummary) -> BackupRestoreSummary = { it() },
) {
    fun exportBackupJson(now: Instant = Instant.now()): String {
        val bundle = SynapseBackupBundle(
            formatVersion = SynapseBackupCodec.CURRENT_FORMAT_VERSION,
            exportedAt = now,
            scaleProfile = readProfile(),
            rememberedScale = readRemembered(),
            selectedScaleDriverId = readSelectedDriver(),
            scaleMeasurements = scaleStore.list(),
            syncCursors = syncStateStore.listCursors(),
            syncedActivityFingerprints = syncStateStore.readSyncedFingerprints(),
            syncRuns = syncStateStore.listSyncRuns(limit = 5_000),
            garminDailySummaries = garminSummaryStore.listAll(),
        )
        return SynapseBackupCodec.encode(bundle)
    }

    fun restoreBackupJson(rawJson: String): BackupRestoreSummary {
        // Decode & validate completely before mutating any local store
        val bundle = SynapseBackupCodec.decode(rawJson)

        val summary = runInTransaction {
            val restoredScaleCount = mergeScale(bundle.scaleMeasurements)
            val restoredRunsCount = mergeSyncState(
                bundle.syncCursors,
                bundle.syncedActivityFingerprints,
                bundle.syncRuns,
            )
            val restoredSummariesCount = garminSummaryStore.mergeFromBackup(bundle.garminDailySummaries)
            BackupRestoreSummary(
                scaleMeasurements = restoredScaleCount,
                garminSummaries = restoredSummariesCount,
                syncRuns = restoredRunsCount,
                profileRestored = bundle.scaleProfile != null,
            )
        }
        bundle.scaleProfile?.let { saveProfile(it) }
        bundle.rememberedScale?.let { saveRemembered(it) }
        bundle.selectedScaleDriverId?.let { saveSelectedDriver(it) }
        return summary
    }

    companion object {
        fun fromContext(context: Context): SynapseBackupManager {
            val appContext = context.applicationContext
            val db = SynapseHealthDatabase.getInstance(appContext)
            val legacyScaleFile = File(appContext.filesDir, ScaleMeasurementLedger.FILE_NAME)
            val scaleStore = SqliteScaleMeasurementStore(db, legacyScaleFile)
            val syncStateStore = SqliteSyncStateStore(db, appContext)
            val garminSummaryStore = SqliteGarminSummaryStore(db)
            val profileStore = ScaleProfileStore(appContext)
            return SynapseBackupManager(
                scaleStore = scaleStore,
                mergeScale = scaleStore::upsertMerged,
                syncStateStore = syncStateStore,
                mergeSyncState = syncStateStore::mergeFromBackup,
                garminSummaryStore = garminSummaryStore,
                readProfile = profileStore::readProfile,
                saveProfile = profileStore::saveProfile,
                readRemembered = profileStore::readRememberedDevice,
                saveRemembered = profileStore::saveRememberedDevice,
                readSelectedDriver = profileStore::readSelectedDriverId,
                saveSelectedDriver = profileStore::saveSelectedDriverId,
                runInTransaction = { block ->
                    val writable = db.writableDatabase
                    writable.beginTransaction()
                    try {
                        val result = block()
                        writable.setTransactionSuccessful()
                        result
                    } finally {
                        writable.endTransaction()
                    }
                },
            )
        }
    }
}
