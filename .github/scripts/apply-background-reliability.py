#!/usr/bin/env python3
"""Apply checked, restart-safe background-generation changes to the extracted Android source."""
from pathlib import Path

BASE = Path("source/app/src/main/java/com/example")


def replace_once(path: Path, old: str, new: str, label: str) -> None:
    source = path.read_text(encoding="utf-8")
    if new in source:
        return
    count = source.count(old)
    if count != 1:
        raise SystemExit(f"{label}: expected exactly one anchor (or an already-applied result), found {count}")
    path.write_text(source.replace(old, new, 1), encoding="utf-8")


# Keep orchestration and file work off Android's UI thread.
replace_once(
    BASE / "background/OmniCriaTaskCoordinator.kt",
    "CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)",
    "CoroutineScope(SupervisorJob() + Dispatchers.IO)",
    "background dispatcher",
)

# Durable task checkpoint entity.
replace_once(
    BASE / "data/Entities.kt",
    '@Entity(\n    tableName = "messages",',
    '''@Entity(tableName = "pending_generation_tasks")
data class PendingGenerationTaskEntity(
    @PrimaryKey val sessionId: Long,
    val prompt: String,
    val attachmentPath: String? = null,
    val attachmentsJson: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "messages",''',
    "pending task entity",
)

# DAO access.
replace_once(
    BASE / "data/OmniCriaDao.kt",
    '''    @Query("SELECT * FROM sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: Long): SessionEntity?
''',
    '''    @Query("SELECT * FROM sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSessionById(sessionId: Long): SessionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPendingGenerationTask(task: PendingGenerationTaskEntity)

    @Query("SELECT * FROM pending_generation_tasks ORDER BY createdAt ASC")
    suspend fun getPendingGenerationTasks(): List<PendingGenerationTaskEntity>

    @Query("DELETE FROM pending_generation_tasks WHERE sessionId = :sessionId")
    suspend fun deletePendingGenerationTask(sessionId: Long)
''',
    "pending task DAO",
)

# Repository API.
replace_once(
    BASE / "data/OmniCriaRepository.kt",
    '''    suspend fun getMessages(sessionId: Long): List<MessageEntity> =
        dao.getMessagesForSession(sessionId)
''',
    '''    suspend fun getMessages(sessionId: Long): List<MessageEntity> =
        dao.getMessagesForSession(sessionId)

    suspend fun savePendingGenerationTask(
        sessionId: Long,
        prompt: String,
        attachmentPath: String?,
        attachmentsJson: String?,
    ) {
        val now = System.currentTimeMillis()
        dao.upsertPendingGenerationTask(
            PendingGenerationTaskEntity(
                sessionId = sessionId,
                prompt = prompt,
                attachmentPath = attachmentPath,
                attachmentsJson = attachmentsJson,
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    suspend fun getPendingGenerationTasks(): List<PendingGenerationTaskEntity> =
        dao.getPendingGenerationTasks()

    suspend fun clearPendingGenerationTask(sessionId: Long) =
        dao.deletePendingGenerationTask(sessionId)
''',
    "pending task repository",
)

# Room registration and non-destructive 6 -> 7 migration.
database = BASE / "data/OmniCriaDatabase.kt"
database_source = database.read_text(encoding="utf-8")


def database_replace(old: str, new: str, label: str) -> None:
    global database_source
    if new in database_source:
        return
    count = database_source.count(old)
    if count != 1:
        raise SystemExit(f"{label}: expected exactly one anchor (or an already-applied result), found {count}")
    database_source = database_source.replace(old, new, 1)


database_replace(
    '''        ToolConnectorEntity::class,
    ],
    version = 6,''',
    '''        ToolConnectorEntity::class,
        PendingGenerationTaskEntity::class,
    ],
    version = 7,''',
    "Room entity/version",
)

migration = '''        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS pending_generation_tasks (
                        sessionId INTEGER NOT NULL,
                        prompt TEXT NOT NULL,
                        attachmentPath TEXT,
                        attachmentsJson TEXT,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL,
                        PRIMARY KEY(sessionId)
                    )
                    """.trimIndent()
                )
            }
        }

'''
database_replace(
    "        fun getInstance(context: Context): OmniCriaDatabase =",
    migration + "        fun getInstance(context: Context): OmniCriaDatabase =",
    "Room migration insertion",
)
database_replace(
    "                        MIGRATION_5_6,\n                    )",
    "                        MIGRATION_5_6,\n                        MIGRATION_6_7,\n                    )",
    "Room migration registration",
)
database.write_text(database_source, encoding="utf-8")

# ViewModel recovery helper. This is inserted after all state-flow properties so its init
# block cannot race the constructor's remaining property initializers.
view_model = BASE / "ui/OmniCriaViewModel.kt"
view_model_source = view_model.read_text(encoding="utf-8")


def view_model_replace(old: str, new: str, label: str) -> None:
    global view_model_source
    if new in view_model_source:
        return
    count = view_model_source.count(old)
    if count != 1:
        raise SystemExit(f"{label}: expected exactly one anchor (or an already-applied result), found {count}")
    view_model_source = view_model_source.replace(old, new, 1)


recovery = '''    /**
     * Requeues unfinished generations after Android reclaims the app process.
     * Existing user/model messages are reused, so restart does not duplicate the request.
     */
    private suspend fun resumePendingGenerationTasks() {
        val pending = runCatching { repository.getPendingGenerationTasks() }
            .onFailure { Log.e(TAG, "Unable to load pending generation tasks", it) }
            .getOrDefault(emptyList())
        for (task in pending) {
            if (generationJobsBySession[task.sessionId]?.isActive == true) continue
            val session = repository.getSessionById(task.sessionId)
            if (session == null) {
                repository.clearPendingGenerationTask(task.sessionId)
                continue
            }
            val attachments = AttachmentRecord.deserializeList(task.attachmentsJson)
            sessionTitlesById[task.sessionId] = session.title
            _sessionGenerationStatuses.update { it - task.sessionId }
            _activeSessionId.value = task.sessionId
            _studioState.update {
                it.copy(
                    activeSessionId = task.sessionId,
                    generationStatus = GenerationStatus.Idle,
                    promptText = "",
                )
            }
            Log.i(TAG, "Resuming interrupted generation for session " + task.sessionId)
            submitPrompt(
                overridePrompt = task.prompt,
                overrideAttachmentPath = task.attachmentPath,
                overrideAttachments = attachments,
                isRetry = true,
            )
        }
    }

    // Run only after the ViewModel's StateFlows and properties have been initialized.
    init {
        viewModelScope.launch(Dispatchers.IO) {
            resumePendingGenerationTasks()
        }
    }

'''
view_model_replace(
    "    fun onPromptChanged(text: String) {",
    recovery + "    fun onPromptChanged(text: String) {",
    "recovery method and initialization",
)

view_model_replace(
    '''    private fun stopGenerationForSession(sessionId: Long) {
        generationJobsBySession.remove(sessionId)?.cancel()
        setSessionStatus(sessionId, GenerationStatus.Idle)
    }''',
    '''    private fun stopGenerationForSession(sessionId: Long) {
        val running = generationJobsBySession.remove(sessionId)
        running?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            repository.clearPendingGenerationTask(sessionId)
        }
        setSessionStatus(sessionId, GenerationStatus.Idle)
    }''',
    "manual cancellation cleanup",
)

view_model_replace(
    '''                } else if (currentJob != null) {
                    sessionTitlesById.putIfAbsent(sessionId, sessionDisplayTitle)
                    generationJobsBySession[sessionId] = currentJob
                }

                // Persist user message before inference''',
    '''                } else if (currentJob != null) {
                    sessionTitlesById.putIfAbsent(sessionId, sessionDisplayTitle)
                    generationJobsBySession[sessionId] = currentJob
                }

                // Save the request before AI/file inference so process death never loses it.
                repository.savePendingGenerationTask(
                    sessionId = sessionId,
                    prompt = effectivePrompt,
                    attachmentPath = attachmentPath,
                    attachmentsJson = AttachmentRecord.serializeList(attachments),
                )

                // Persist user message before inference''',
    "persist request before inference",
)

view_model_replace(
    '''                        lastMsg != null &&
                            lastMsg.role == MessageRole.MODEL &&
                            lastMsg.content.isBlank() &&
                            lastMsg.errorMessage != null &&
                            userMatches(secondLast) -> {''',
    '''                        lastMsg != null &&
                            lastMsg.role == MessageRole.MODEL &&
                            userMatches(secondLast) -> {''',
    "reuse interrupted model placeholder",
)

view_model_replace(
    '''                            epistemicConfidence = 95,
                        )
                    )
                    setSessionStatus(sessionId, GenerationStatus.Idle)''',
    '''                            epistemicConfidence = 95,
                        )
                    )
                    repository.clearPendingGenerationTask(sessionId)
                    setSessionStatus(sessionId, GenerationStatus.Idle)''',
    "safety terminal cleanup",
)

view_model_replace(
    '''                    )
                )

                setSessionStatus(sessionId, GenerationStatus.Idle)
                sessionTitlesById.remove(sessionId)''',
    '''                    )
                )

                repository.clearPendingGenerationTask(sessionId)
                setSessionStatus(sessionId, GenerationStatus.Idle)
                sessionTitlesById.remove(sessionId)''',
    "success terminal cleanup",
)

old_terminal = "                val finalSid = assignedSessionId\n                if (finalSid != null) {"
timeout_start = view_model_source.index("            } catch (e: TimeoutCancellationException) {")
timeout_end = view_model_source.index("            } catch (e: CancellationException) {", timeout_start)
timeout_block = view_model_source[timeout_start:timeout_end]
if "                    repository.clearPendingGenerationTask(finalSid)" not in timeout_block:
    if timeout_block.count(old_terminal) != 1:
        raise SystemExit("timeout cleanup: expected exactly one final-session anchor")
    timeout_block = timeout_block.replace(
        old_terminal,
        old_terminal + "\n                    repository.clearPendingGenerationTask(finalSid)",
        1,
    )
    view_model_source = view_model_source[:timeout_start] + timeout_block + view_model_source[timeout_end:]

view_model_replace(
    '''                    val finalSid = assignedSessionId
                    if (finalSid != null) {
                        setSessionStatus(finalSid, GenerationStatus.Idle)''',
    '''                    val finalSid = assignedSessionId
                    if (finalSid != null) {
                        repository.clearPendingGenerationTask(finalSid)
                        setSessionStatus(finalSid, GenerationStatus.Idle)''',
    "user cancellation terminal cleanup",
)

error_start = view_model_source.index(
    "            } catch (e: Exception) {",
    view_model_source.index("            } catch (e: CancellationException) {"),
)
finally_start = view_model_source.index("            } finally {", error_start)
error_block = view_model_source[error_start:finally_start]
if "                    repository.clearPendingGenerationTask(finalSid)" not in error_block:
    if error_block.count(old_terminal) != 1:
        raise SystemExit("exception cleanup: expected exactly one final-session anchor")
    error_block = error_block.replace(
        old_terminal,
        old_terminal + "\n                    repository.clearPendingGenerationTask(finalSid)",
        1,
    )
    view_model_source = view_model_source[:error_start] + error_block + view_model_source[finally_start:]

view_model.write_text(view_model_source, encoding="utf-8")

# Fail the build early if any piece of the persistence contract was omitted.
checks = {
    "Room entity registered": "PendingGenerationTaskEntity::class" in database_source,
    "Room migration registered": "MIGRATION_6_7" in database_source,
    "DAO queue read": "getPendingGenerationTasks" in (BASE / "data/OmniCriaDao.kt").read_text(),
    "Repository checkpoint": "savePendingGenerationTask" in (BASE / "data/OmniCriaRepository.kt").read_text(),
    "ViewModel enqueue": "repository.savePendingGenerationTask" in view_model_source,
    "ViewModel recovery": "private suspend fun resumePendingGenerationTasks" in view_model_source,
    "UI thread avoided": "Dispatchers.IO)" in (BASE / "background/OmniCriaTaskCoordinator.kt").read_text(),
}
failed = [name for name, ok in checks.items() if not ok]
if failed:
    raise SystemExit("Background reliability edits incomplete: " + ", ".join(failed))

print("Applied persistent task checkpointing, post-init recovery, Room 6->7 migration, and IO orchestration.")
