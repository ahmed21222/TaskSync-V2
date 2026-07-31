package com.example.tasksyncprojectmanagementapp.data.repository;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.util.Log;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

import com.example.tasksyncprojectmanagementapp.PendingDeletion;
import com.example.tasksyncprojectmanagementapp.Project;
import com.example.tasksyncprojectmanagementapp.Task;
import com.example.tasksyncprojectmanagementapp.data.local.AppDatabaseHelper;
import com.example.tasksyncprojectmanagementapp.data.local.ProjectDao;
import com.example.tasksyncprojectmanagementapp.data.local.SyncMetadataDao;
import com.example.tasksyncprojectmanagementapp.data.local.TaskDao;
import com.example.tasksyncprojectmanagementapp.data.local.UserDao;
import com.example.tasksyncprojectmanagementapp.data.remote.FirestoreService;
import com.example.tasksyncprojectmanagementapp.data.remote.RemoteDataException;
import com.example.tasksyncprojectmanagementapp.data.remote.RemoteProjectSnapshot;
import com.example.tasksyncprojectmanagementapp.data.remote.RemoteSyncDataSource;
import com.example.tasksyncprojectmanagementapp.data.remote.RemoteTaskSnapshot;
import com.example.tasksyncprojectmanagementapp.domain.FirestoreBatchChunker;
import com.example.tasksyncprojectmanagementapp.domain.ValidationUtils;
import com.example.tasksyncprojectmanagementapp.domain.ProjectStatus;
import com.example.tasksyncprojectmanagementapp.domain.SyncConflictResolver;
import com.example.tasksyncprojectmanagementapp.domain.TaskPriority;
import com.example.tasksyncprojectmanagementapp.domain.TaskStatus;
import com.example.tasksyncprojectmanagementapp.sync.SyncResult;
import com.example.tasksyncprojectmanagementapp.sync.SyncState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Timestamp-aware, tombstone-preserving local/remote reconciliation.
 *
 * <p>The production singleton owns the process-wide execution lock and observable
 * state. The injected constructors remain available for deterministic tests.
 * Synchronization is deliberately blocking because {@code SyncWorker} invokes it
 * on a background thread. Dirty flags are cleared only with an expected
 * {@code updatedAt}, after the matching Firestore batch succeeds.</p>
 */
public final class SyncRepository {

    public interface NetworkStatusProvider {
        boolean isNetworkAvailable();
    }

    private static final String TAG = "TaskSync";
    // Each live task invokes one parent-document access in Firestore Security Rules.
    private static final int RULE_CHECKED_TASK_BATCH_SIZE = 20;
    private static volatile SyncRepository instance;

    private final UserDao userDao;
    private final ProjectDao projectDao;
    private final TaskDao taskDao;
    private final SyncMetadataDao syncMetadataDao;
    private final RemoteSyncDataSource remote;
    private final NetworkStatusProvider networkStatusProvider;
    private final ReentrantLock executionLock = new ReentrantLock();
    private final MutableLiveData<SyncState> state =
            new MutableLiveData<>(SyncState.idle());

    public static SyncRepository getInstance(Context context) {
        SyncRepository local = instance;
        if (local == null) {
            synchronized (SyncRepository.class) {
                local = instance;
                if (local == null) {
                    Context appContext = Objects.requireNonNull(
                            context,
                            "context"
                    ).getApplicationContext();
                    local = new SyncRepository(
                            new AppDatabaseHelper(appContext),
                            new FirestoreService(),
                            systemNetworkProvider(appContext)
                    );
                    instance = local;
                }
            }
        }
        return local;
    }

    /**
     * Injectable constructor for synchronization tests. App code must use
     * {@link #getInstance(Context)} so every production run shares one lock.
     */
    public SyncRepository(
            AppDatabaseHelper databaseHelper,
            RemoteSyncDataSource remote,
            NetworkStatusProvider networkStatusProvider
    ) {
        AppDatabaseHelper localDatabase = Objects.requireNonNull(
                databaseHelper,
                "databaseHelper"
        );
        userDao = new UserDao(localDatabase);
        syncMetadataDao = new SyncMetadataDao(localDatabase);
        projectDao = new ProjectDao(localDatabase, syncMetadataDao);
        taskDao = new TaskDao(localDatabase, projectDao, syncMetadataDao);
        this.remote = Objects.requireNonNull(remote, "remote");
        this.networkStatusProvider = Objects.requireNonNull(
                networkStatusProvider,
                "networkStatusProvider"
        );
    }

    public LiveData<SyncState> getState() {
        return state;
    }

    /**
     * Serializes callers on this repository. Production code always uses the
     * process singleton, so no two Firebase reconciliation runs can overlap.
     */
    public SyncResult syncNow(int localUserId, String expectedUid) {
        executionLock.lock();
        try {
            state.postValue(SyncState.syncing());
            SyncResult result = performSync(localUserId, expectedUid);
            state.postValue(SyncState.finished(result));
            return result;
        } finally {
            executionLock.unlock();
        }
    }

    public boolean isSyncInProgress() {
        return executionLock.isLocked();
    }

    private SyncResult performSync(int localUserId, String expectedUid) {
        if (!isNetworkAvailable()) {
            return SyncResult.offline();
        }
        if (!hasMatchingIdentity(localUserId, expectedUid)) {
            return SyncResult.authenticationRequired();
        }

        int downloaded = 0;
        int uploaded = 0;
        int failed = 0;
        String diagnostic = "";

        try {
            List<RemoteProjectSnapshot> remoteProjects =
                    remote.fetchProjects(expectedUid);
            verifyIdentityStillCurrent(localUserId, expectedUid);
            List<RemoteTaskSnapshot> remoteTasks = remote.fetchTasks(expectedUid);
            verifyIdentityStillCurrent(localUserId, expectedUid);

            Map<String, RemoteProjectSnapshot> remoteProjectsById =
                    indexRemoteProjects(remoteProjects);
            Map<String, RemoteTaskSnapshot> remoteTasksById =
                    indexRemoteTasks(remoteTasks);

            materializeDeletionIntents(
                    localUserId,
                    remoteProjectsById,
                    remoteTasksById
            );
            BatchResult remoteProjectApplyResult = applyRemoteProjectWinners(
                    localUserId,
                    expectedUid,
                    remoteProjectsById
            );
            downloaded += remoteProjectApplyResult.succeeded;
            failed += remoteProjectApplyResult.failed;
            diagnostic = firstDiagnostic(
                    diagnostic,
                    remoteProjectApplyResult.diagnostic
            );
            materializeChildrenOfDeletedRemoteProjects(
                    localUserId,
                    remoteProjectsById,
                    remoteTasksById
            );
            BatchResult remoteTaskApplyResult = applyRemoteTaskWinners(
                    localUserId,
                    expectedUid,
                    remoteTasksById
            );
            downloaded += remoteTaskApplyResult.succeeded;
            failed += remoteTaskApplyResult.failed;
            diagnostic = firstDiagnostic(
                    diagnostic,
                    remoteTaskApplyResult.diagnostic
            );

            projectDao.recalculateAllProjectProgress(localUserId, true);

            BatchResult projectPlanningResult = new BatchResult();
            List<ProjectUpload> projectUploads = planProjectUploads(
                    localUserId,
                    expectedUid,
                    remoteProjectsById,
                    projectPlanningResult
            );
            failed += projectPlanningResult.failed;
            diagnostic = firstDiagnostic(
                    diagnostic,
                    projectPlanningResult.diagnostic
            );
            BatchResult projectBatchResult = uploadProjects(
                    localUserId,
                    expectedUid,
                    projectUploads,
                    remoteProjectsById
            );
            uploaded += projectBatchResult.succeeded;
            failed += projectBatchResult.failed;
            diagnostic = firstDiagnostic(diagnostic, projectBatchResult.diagnostic);

            verifyIdentityStillCurrent(localUserId, expectedUid);

            BatchResult taskPlanningResult = new BatchResult();
            List<TaskUpload> taskUploads = planTaskUploads(
                    localUserId,
                    expectedUid,
                    remoteTasksById,
                    remoteProjectsById,
                    taskPlanningResult
            );
            failed += taskPlanningResult.failed;
            diagnostic = firstDiagnostic(
                    diagnostic,
                    taskPlanningResult.diagnostic
            );
            BatchResult taskBatchResult = uploadTasks(
                    localUserId,
                    expectedUid,
                    taskUploads
            );
            uploaded += taskBatchResult.succeeded;
            failed += taskBatchResult.failed;
            diagnostic = firstDiagnostic(diagnostic, taskBatchResult.diagnostic);

            if (syncMetadataDao.hasPendingSyncWork(localUserId)) {
                failed = Math.max(1, failed);
                diagnostic = firstDiagnostic(diagnostic, "local_changes_pending");
            }

            if (failed > 0) {
                return SyncResult.partial(
                        uploaded,
                        downloaded,
                        failed,
                        diagnostic
                );
            }
            return SyncResult.success(uploaded, downloaded);
        } catch (RemoteDataException exception) {
            logFailure("remote_" + exception.getReason().name());
            if (exception.getReason() == RemoteDataException.Reason.UNAUTHENTICATED) {
                return SyncResult.authenticationRequired();
            }
            if (exception.getReason() == RemoteDataException.Reason.OFFLINE) {
                return uploaded == 0 && downloaded == 0
                        ? SyncResult.offline()
                        : SyncResult.partial(
                                uploaded,
                                downloaded,
                                Math.max(1, failed),
                                "offline"
                        );
            }
            return uploaded > 0 || downloaded > 0
                    ? SyncResult.partial(
                            uploaded,
                            downloaded,
                            Math.max(1, failed),
                            remoteDiagnostic(exception)
                    )
                    : SyncResult.failed(remoteDiagnostic(exception));
        } catch (AuthenticationChangedException exception) {
            return SyncResult.authenticationRequired();
        } catch (RuntimeException exception) {
            logFailure("local_" + exception.getClass().getSimpleName());
            return uploaded > 0 || downloaded > 0
                    ? SyncResult.partial(
                            uploaded,
                            downloaded,
                            Math.max(1, failed),
                            "local_storage"
                    )
                    : SyncResult.failed("local_storage");
        }
    }

    /**
     * Converts v6 hard-delete queue entries into v7 tombstones before normal
     * reconciliation. Current v7 deletes already have a local tombstone; this
     * path is principally what prevents legacy remote documents from returning
     * after an upgrade.
     */
    private void materializeDeletionIntents(
            int localUserId,
            Map<String, RemoteProjectSnapshot> remoteProjects,
            Map<String, RemoteTaskSnapshot> remoteTasks
    ) {
        List<PendingDeletion> intents =
                syncMetadataDao.getPendingDeletions(localUserId);
        if (intents.isEmpty()) {
            return;
        }

        Map<String, Project> localProjects = indexLocalProjects(
                projectDao.getUserProjectsIncludingDeleted(localUserId)
        );
        Map<String, Task> localTasks = indexLocalTasks(
                taskDao.getUserTasksIncludingDeleted(localUserId)
        );

        for (PendingDeletion intent : intents) {
            String stableId = deletionStableId(intent);
            if (stableId.isEmpty()) {
                // Keep malformed legacy deletion guards. Discarding one could allow an old
                // device to recreate a record that this device can no longer identify safely.
                logFailure("legacy_deletion_missing_stable_id");
                continue;
            }

            long intentTimestamp = deletionTimestamp(intent);
            if ("project".equals(intent.getEntityType())) {
                Project local = localProjects.get(stableId);
                RemoteProjectSnapshot remote = remoteProjects.get(stableId);

                if (local != null && !local.isDeleted()) {
                    projectDao.deleteProject(local.getId(), localUserId);
                    local = projectDao.getProjectByIdIncludingDeleted(
                            local.getId(),
                            localUserId
                    );
                } else if (local == null && remote != null && !remote.isDeleted()) {
                    long tombstoneAt = nextTimestamp(
                            intentTimestamp,
                            remote.getUpdatedAt()
                    );
                    projectDao.upsertProjectFromRemote(
                            localUserId,
                            stableId,
                            stableId,
                            remote.getTitle(),
                            remote.getMembers(),
                            ProjectStatus.normalize(remote.getStatus()),
                            remote.getProgress(),
                            normalizedCreatedAt(remote),
                            tombstoneAt,
                            tombstoneAt
                    );
                    int localId = projectDao.getProjectIdByStableId(
                            stableId,
                            localUserId
                    );
                    local = localId > 0
                            ? projectDao.getProjectByIdIncludingDeleted(
                            localId,
                            localUserId
                    )
                            : null;
                }

                int localProjectId = local == null
                        ? projectDao.getProjectIdByStableId(stableId, localUserId)
                        : local.getId();
                materializeDeletedProjectTasks(
                        localUserId,
                        stableId,
                        localProjectId,
                        intentTimestamp,
                        localTasks,
                        remoteTasks
                );

                if (remote != null && remote.isDeleted()) {
                    syncMetadataDao.removeIfUnchanged(
                            localUserId,
                            intent.getId(),
                            intent.getUpdatedAt()
                    );
                }
                continue;
            }

            if (!"task".equals(intent.getEntityType())) {
                logFailure("legacy_deletion_unknown_type");
                continue;
            }

            Task local = localTasks.get(stableId);
            RemoteTaskSnapshot remote = remoteTasks.get(stableId);
            if (local != null && !local.isDeleted()) {
                taskDao.deleteTask(local.getId(), localUserId);
            } else if (local == null && remote != null && !remote.isDeleted()) {
                int localProjectId = projectDao.getProjectIdByStableId(
                        remote.getProjectStableId(),
                        localUserId
                );
                long tombstoneAt = nextTimestamp(
                        intentTimestamp,
                        remote.getUpdatedAt()
                );
                taskDao.upsertTaskFromRemoteDuringBulkSync(
                        localUserId,
                        stableId,
                        stableId,
                        localProjectId,
                        remote.getProjectStableId(),
                        remote.getTitle(),
                        remote.getSquad(),
                        TaskStatus.normalize(remote.getStatus()),
                        remote.getDueDate(),
                        TaskPriority.normalize(remote.getPriority()),
                        remote.getAssignee(),
                        normalizedCreatedAt(remote),
                        tombstoneAt,
                        tombstoneAt
                );
            }
            if (remote != null && remote.isDeleted()) {
                syncMetadataDao.removeIfUnchanged(
                        localUserId,
                        intent.getId(),
                        intent.getUpdatedAt()
                );
            }
        }
    }

    private void materializeDeletedProjectTasks(
            int localUserId,
            String projectStableId,
            int localProjectId,
            long projectDeletionTimestamp,
            Map<String, Task> localTasks,
            Map<String, RemoteTaskSnapshot> remoteTasks
    ) {
        for (RemoteTaskSnapshot remoteTask : remoteTasks.values()) {
            if (remoteTask.isDeleted()
                    || !projectStableId.equals(
                    remoteTask.getProjectStableId())) {
                continue;
            }
            Task localTask = localTasks.get(remoteTask.getStableId());
            if (localTask != null) {
                if (!localTask.isDeleted()) {
                    taskDao.deleteTask(localTask.getId(), localUserId);
                }
                continue;
            }
            long tombstoneAt = nextTimestamp(
                    projectDeletionTimestamp,
                    remoteTask.getUpdatedAt()
            );
            taskDao.upsertTaskFromRemoteDuringBulkSync(
                    localUserId,
                    remoteTask.getStableId(),
                    remoteTask.getStableId(),
                    localProjectId,
                    projectStableId,
                    remoteTask.getTitle(),
                    remoteTask.getSquad(),
                    TaskStatus.normalize(remoteTask.getStatus()),
                    remoteTask.getDueDate(),
                    TaskPriority.normalize(remoteTask.getPriority()),
                    remoteTask.getAssignee(),
                    normalizedCreatedAt(remoteTask),
                    tombstoneAt,
                    tombstoneAt
            );
        }
    }

    /**
     * Heals a valid partial-cloud state where a project tombstone committed but
     * its child-task tombstone batch did not. A fresh device must be able to
     * synthesize and upload those child tombstones without a legacy queue row.
     */
    private void materializeChildrenOfDeletedRemoteProjects(
            int localUserId,
            Map<String, RemoteProjectSnapshot> remoteProjects,
            Map<String, RemoteTaskSnapshot> remoteTasks
    ) {
        for (RemoteTaskSnapshot remoteTask : remoteTasks.values()) {
            if (remoteTask.isDeleted()) {
                continue;
            }
            RemoteProjectSnapshot parent = remoteProjects.get(
                    remoteTask.getProjectStableId()
            );
            if (parent == null || !parent.isDeleted()) {
                continue;
            }
            int localProjectId = projectDao.getProjectIdByStableId(
                    parent.getStableId(),
                    localUserId
            );
            long tombstoneAt = nextTimestamp(
                    Math.max(parent.getUpdatedAt(), parent.getDeletedAt()),
                    remoteTask.getUpdatedAt()
            );
            int localTaskId = taskDao.upsertTaskFromRemoteDuringBulkSync(
                    localUserId,
                    remoteTask.getStableId(),
                    remoteTask.getStableId(),
                    localProjectId,
                    parent.getStableId(),
                    remoteTask.getTitle(),
                    remoteTask.getSquad(),
                    TaskStatus.normalize(remoteTask.getStatus()),
                    remoteTask.getDueDate(),
                    TaskPriority.normalize(remoteTask.getPriority()),
                    remoteTask.getAssignee(),
                    normalizedCreatedAt(remoteTask),
                    tombstoneAt,
                    tombstoneAt
            );
            Task localTask = localTaskId < 1
                    ? null
                    : taskDao.getTaskByIdIncludingDeleted(
                    localTaskId,
                    localUserId
            );
            long pendingAt = localTask == null
                    ? tombstoneAt
                    : localTask.getUpdatedAt();
            if (localTask == null
                    || !localTask.isDeleted()
                    || !taskDao.markPendingWithUpdatedAt(
                    localTaskId,
                    pendingAt
            )) {
                logFailure("project_child_tombstone_rejected");
            }
        }
    }

    private String deletionStableId(PendingDeletion deletion) {
        String stableId = safe(deletion.getStableId()).trim();
        return stableId.isEmpty()
                ? safe(deletion.getFirebaseId()).trim()
                : stableId;
    }

    private long deletionTimestamp(PendingDeletion deletion) {
        long timestamp = Math.max(
                deletion.getCreatedAt(),
                deletion.getUpdatedAt()
        );
        return timestamp > 0L ? timestamp : System.currentTimeMillis();
    }

    private void clearDeletionIntents(
            int localUserId,
            String entityType,
            String stableId
    ) {
        for (PendingDeletion deletion :
                syncMetadataDao.getPendingDeletions(localUserId)) {
            if (entityType.equals(deletion.getEntityType())
                    && stableId.equals(deletionStableId(deletion))) {
                syncMetadataDao.removeIfUnchanged(
                        localUserId,
                        deletion.getId(),
                        deletion.getUpdatedAt()
                );
            }
        }
    }

    private BatchResult applyRemoteProjectWinners(
            int localUserId,
            String uid,
            Map<String, RemoteProjectSnapshot> remoteById
    ) throws AuthenticationChangedException {
        Map<String, Project> localById = indexLocalProjects(
                projectDao.getUserProjectsIncludingDeleted(localUserId)
        );
        BatchResult result = new BatchResult();
        for (RemoteProjectSnapshot remoteProject : remoteById.values()) {
            verifyIdentityStillCurrent(localUserId, uid);
            Project localProject = localById.get(remoteProject.getStableId());
            SyncConflictResolver.Resolution resolution = resolve(
                    localProject,
                    remoteProject
            );
            boolean accepted = true;
            if (resolution == SyncConflictResolver.Resolution.APPLY_REMOTE
                    || (resolution == SyncConflictResolver.Resolution.NO_ACTION
                    && localProject != null
                    && !sameProjectContent(localProject, remoteProject))) {
                if (applyRemoteProject(localUserId, remoteProject)) {
                    result.succeeded++;
                } else {
                    accepted = false;
                    result.failed++;
                    result.diagnostic = firstDiagnostic(
                            result.diagnostic,
                            "remote_project_rejected"
                    );
                }
            } else if (resolution == SyncConflictResolver.Resolution.NO_ACTION
                    && localProject != null) {
                projectDao.markSyncedIfUnchanged(
                        localProject.getId(),
                        localProject.getStableId(),
                        localProject.getUpdatedAt()
                );
            }
            if (accepted && remoteProject.isDeleted()) {
                clearDeletionIntents(
                        localUserId,
                        "project",
                        remoteProject.getStableId()
                );
            }
        }
        return result;
    }

    private BatchResult applyRemoteTaskWinners(
            int localUserId,
            String uid,
            Map<String, RemoteTaskSnapshot> remoteById
    ) throws AuthenticationChangedException {
        Map<String, Task> localById = indexLocalTasks(
                taskDao.getUserTasksIncludingDeleted(localUserId)
        );
        BatchResult result = new BatchResult();
        for (RemoteTaskSnapshot remoteTask : remoteById.values()) {
            verifyIdentityStillCurrent(localUserId, uid);
            Task localTask = localById.get(remoteTask.getStableId());
            SyncConflictResolver.Resolution resolution = resolve(
                    localTask,
                    remoteTask
            );
            boolean accepted = true;
            if (resolution == SyncConflictResolver.Resolution.APPLY_REMOTE
                    || (resolution == SyncConflictResolver.Resolution.NO_ACTION
                    && localTask != null
                    && !sameTaskContent(localTask, remoteTask))) {
                if (applyRemoteTask(localUserId, remoteTask)) {
                    result.succeeded++;
                } else {
                    accepted = false;
                    result.failed++;
                    result.diagnostic = firstDiagnostic(
                            result.diagnostic,
                            "remote_task_rejected"
                    );
                }
            } else if (resolution == SyncConflictResolver.Resolution.NO_ACTION
                    && localTask != null) {
                taskDao.markSyncedIfUnchanged(
                        localTask.getId(),
                        localTask.getStableId(),
                        localTask.getUpdatedAt()
                );
            }
            if (accepted && remoteTask.isDeleted()) {
                clearDeletionIntents(
                        localUserId,
                        "task",
                        remoteTask.getStableId()
                );
            }
        }
        return result;
    }

    private List<ProjectUpload> planProjectUploads(
            int localUserId,
            String uid,
            Map<String, RemoteProjectSnapshot> remoteById,
            BatchResult planningResult
    ) {
        List<ProjectUpload> uploads = new ArrayList<>();
        for (Project project :
                projectDao.getUserProjectsIncludingDeleted(localUserId)) {
            RemoteProjectSnapshot remoteProject = remoteById.get(
                    project.getStableId()
            );
            SyncConflictResolver.Resolution resolution = resolve(
                    project,
                    remoteProject
            );
            if (resolution == SyncConflictResolver.Resolution.UPLOAD_LOCAL) {
                if (!isUploadable(project)) {
                    planningResult.failed++;
                    planningResult.diagnostic = firstDiagnostic(
                            planningResult.diagnostic,
                            "local_project_requires_edit"
                    );
                    continue;
                }
                if (remoteProject != null
                        && project.isDeleted()
                        && !remoteProject.isDeleted()
                        && project.getUpdatedAt() <= remoteProject.getUpdatedAt()) {
                    long tombstoneUpdatedAt = nextTimestamp(
                            project.getUpdatedAt(),
                            remoteProject.getUpdatedAt()
                    );
                    projectDao.markPendingWithUpdatedAt(
                            project.getId(),
                            tombstoneUpdatedAt
                    );
                    Project refreshed = findProjectByStableId(
                            projectDao.getUserProjectsIncludingDeleted(localUserId),
                            project.getStableId()
                    );
                    if (refreshed != null) {
                        project = refreshed;
                    }
                }
                uploads.add(new ProjectUpload(
                        project,
                        toRemoteProject(project, uid)
                ));
            } else if (resolution == SyncConflictResolver.Resolution.NO_ACTION
                    && remoteProject != null
                    && remoteProject.isCanonicalWriteRequired()) {
                if (!isUploadable(project)) {
                    planningResult.failed++;
                    planningResult.diagnostic = firstDiagnostic(
                            planningResult.diagnostic,
                            "local_project_requires_edit"
                    );
                    continue;
                }
                long canonicalUpdatedAt = nextTimestamp(
                        project.getUpdatedAt(),
                        remoteProject.getUpdatedAt()
                );
                if (projectDao.markPendingWithUpdatedAt(
                        project.getId(),
                        canonicalUpdatedAt
                )) {
                    Project refreshed = findProjectByStableId(
                            projectDao.getUserProjectsIncludingDeleted(localUserId),
                            project.getStableId()
                    );
                    if (refreshed != null) {
                        uploads.add(new ProjectUpload(
                                refreshed,
                                toRemoteProject(refreshed, uid)
                        ));
                    }
                }
            }
        }
        return uploads;
    }

    private List<TaskUpload> planTaskUploads(
            int localUserId,
            String uid,
            Map<String, RemoteTaskSnapshot> remoteById,
            Map<String, RemoteProjectSnapshot> remoteProjectsById,
            BatchResult planningResult
    ) {
        List<TaskUpload> uploads = new ArrayList<>();
        for (Task task : taskDao.getUserTasksIncludingDeleted(localUserId)) {
            RemoteTaskSnapshot remoteTask = remoteById.get(task.getStableId());
            SyncConflictResolver.Resolution resolution = resolve(task, remoteTask);
            if (resolution == SyncConflictResolver.Resolution.UPLOAD_LOCAL) {
                if (!isUploadable(task)) {
                    planningResult.failed++;
                    planningResult.diagnostic = firstDiagnostic(
                            planningResult.diagnostic,
                            "local_task_requires_edit"
                    );
                    continue;
                }
                if (!hasRemoteParentForLiveTask(task, remoteProjectsById)) {
                    planningResult.failed++;
                    planningResult.diagnostic = firstDiagnostic(
                            planningResult.diagnostic,
                            "task_parent_not_synced"
                    );
                    continue;
                }
                if (remoteTask != null
                        && task.isDeleted()
                        && !remoteTask.isDeleted()
                        && task.getUpdatedAt() <= remoteTask.getUpdatedAt()) {
                    long tombstoneUpdatedAt = nextTimestamp(
                            task.getUpdatedAt(),
                            remoteTask.getUpdatedAt()
                    );
                    taskDao.markPendingWithUpdatedAt(
                            task.getId(),
                            tombstoneUpdatedAt
                    );
                    Task refreshed = findTaskByStableId(
                            taskDao.getUserTasksIncludingDeleted(localUserId),
                            task.getStableId()
                    );
                    if (refreshed != null) {
                        task = refreshed;
                    }
                }
                uploads.add(new TaskUpload(task, toRemoteTask(task, uid)));
            } else if (resolution == SyncConflictResolver.Resolution.NO_ACTION
                    && remoteTask != null
                    && remoteTask.isCanonicalWriteRequired()) {
                if (!isUploadable(task)) {
                    planningResult.failed++;
                    planningResult.diagnostic = firstDiagnostic(
                            planningResult.diagnostic,
                            "local_task_requires_edit"
                    );
                    continue;
                }
                if (!hasRemoteParentForLiveTask(task, remoteProjectsById)) {
                    planningResult.failed++;
                    planningResult.diagnostic = firstDiagnostic(
                            planningResult.diagnostic,
                            "task_parent_not_synced"
                    );
                    continue;
                }
                long canonicalUpdatedAt = nextTimestamp(
                        task.getUpdatedAt(),
                        remoteTask.getUpdatedAt()
                );
                if (taskDao.markPendingWithUpdatedAt(
                        task.getId(),
                        canonicalUpdatedAt
                )) {
                    Task refreshed = findTaskByStableId(
                            taskDao.getUserTasksIncludingDeleted(localUserId),
                            task.getStableId()
                    );
                    if (refreshed != null) {
                        uploads.add(new TaskUpload(
                                refreshed,
                                toRemoteTask(refreshed, uid)
                        ));
                    } else {
                        planningResult.failed++;
                        planningResult.diagnostic = firstDiagnostic(
                                planningResult.diagnostic,
                                "task_parent_not_synced"
                        );
                    }
                }
            }
        }
        return uploads;
    }

    private boolean isUploadable(Project project) {
        String title = safe(project.getTitle()).trim();
        return ValidationUtils.isValidStableId(project.getStableId())
                && !title.isEmpty()
                && title.length() <= 200
                && project.getMembers() >= 0
                && project.getMembers() <= 10_000
                && ProjectStatus.isCanonical(project.getStatus())
                && project.getProgress() >= 0
                && project.getProgress() <= 100
                && project.getCreatedAt() > 0L
                && project.getUpdatedAt() >= project.getCreatedAt()
                && (project.getDeletedAt() == 0L
                || (project.getDeletedAt() >= project.getCreatedAt()
                && project.getDeletedAt() <= project.getUpdatedAt()));
    }

    private boolean isUploadable(Task task) {
        String title = safe(task.getTitle()).trim();
        String dueDate = safe(task.getDueDate()).trim();
        return ValidationUtils.isValidStableId(task.getStableId())
                && ValidationUtils.isValidStableId(task.getProjectStableId())
                && !title.isEmpty()
                && title.length() <= 200
                && safe(task.getSquad()).trim().length() <= 120
                && TaskStatus.isCanonical(task.getStatus())
                && dueDate.length() <= 64
                && (task.isDeleted() || ValidationUtils.isIsoDate(dueDate))
                && TaskPriority.isCanonical(task.getPriority())
                && safe(task.getAssignee()).trim().length() <= 120
                && task.getCreatedAt() > 0L
                && task.getUpdatedAt() >= task.getCreatedAt()
                && (task.getDeletedAt() == 0L
                || (task.getDeletedAt() >= task.getCreatedAt()
                && task.getDeletedAt() <= task.getUpdatedAt()));
    }

    private BatchResult uploadProjects(
            int localUserId,
            String uid,
            List<ProjectUpload> uploads,
            Map<String, RemoteProjectSnapshot> remoteById
    ) throws AuthenticationChangedException, RemoteDataException {
        BatchResult result = new BatchResult();
        for (List<ProjectUpload> batch : FirestoreBatchChunker.chunk(uploads)) {
            verifyIdentityStillCurrent(localUserId, uid);
            List<RemoteProjectSnapshot> remoteBatch = new ArrayList<>();
            for (ProjectUpload upload : batch) {
                remoteBatch.add(upload.remote);
            }
            try {
                remote.writeProjects(uid, remoteBatch);
                verifyIdentityStillCurrent(localUserId, uid);
                for (ProjectUpload upload : batch) {
                    // The write has committed even if a concurrent local edit prevents its
                    // dirty flag from being cleared. This snapshot is therefore a valid parent
                    // boundary for task writes in the remainder of this run.
                    remoteById.put(upload.remote.getStableId(), upload.remote);
                    boolean markedSynced = projectDao.markSyncedIfUnchanged(
                            upload.local.getId(),
                            upload.local.getStableId(),
                            upload.local.getUpdatedAt()
                    );
                    if (markedSynced && upload.local.isDeleted()) {
                        clearDeletionIntents(
                                localUserId,
                                "project",
                                upload.local.getStableId()
                        );
                    }
                    result.succeeded++;
                }
            } catch (RemoteDataException exception) {
                if (exception.getReason()
                        == RemoteDataException.Reason.UNAUTHENTICATED) {
                    throw exception;
                }
                result.failed += batch.size();
                result.diagnostic = firstDiagnostic(
                        result.diagnostic,
                        remoteDiagnostic(exception)
                );
                logFailure("project_batch_" + exception.getReason().name());
                if (isTerminalForCurrentRun(exception)) {
                    result.failed += remainingAfter(uploads, result);
                    break;
                }
            }
        }
        return result;
    }

    private boolean hasRemoteParentForLiveTask(
            Task task,
            Map<String, RemoteProjectSnapshot> remoteProjectsById
    ) {
        if (task.isDeleted()) {
            // Tombstones must remain uploadable even after their parent tombstone committed.
            return true;
        }
        RemoteProjectSnapshot parent = remoteProjectsById.get(
                safe(task.getProjectStableId()).trim()
        );
        return parent != null && !parent.isDeleted();
    }

    private BatchResult uploadTasks(
            int localUserId,
            String uid,
            List<TaskUpload> uploads
    ) throws AuthenticationChangedException, RemoteDataException {
        BatchResult result = new BatchResult();
        for (List<TaskUpload> batch : FirestoreBatchChunker.chunk(
                uploads,
                RULE_CHECKED_TASK_BATCH_SIZE
        )) {
            verifyIdentityStillCurrent(localUserId, uid);
            List<RemoteTaskSnapshot> remoteBatch = new ArrayList<>();
            for (TaskUpload upload : batch) {
                remoteBatch.add(upload.remote);
            }
            try {
                remote.writeTasks(uid, remoteBatch);
                verifyIdentityStillCurrent(localUserId, uid);
                for (TaskUpload upload : batch) {
                    boolean markedSynced = taskDao.markSyncedIfUnchanged(
                            upload.local.getId(),
                            upload.local.getStableId(),
                            upload.local.getUpdatedAt()
                    );
                    if (markedSynced && upload.local.isDeleted()) {
                        clearDeletionIntents(
                                localUserId,
                                "task",
                                upload.local.getStableId()
                        );
                    }
                    result.succeeded++;
                }
            } catch (RemoteDataException exception) {
                if (exception.getReason()
                        == RemoteDataException.Reason.UNAUTHENTICATED) {
                    throw exception;
                }
                result.failed += batch.size();
                result.diagnostic = firstDiagnostic(
                        result.diagnostic,
                        remoteDiagnostic(exception)
                );
                logFailure("task_batch_" + exception.getReason().name());
                if (isTerminalForCurrentRun(exception)) {
                    result.failed += remainingAfter(uploads, result);
                    break;
                }
            }
        }
        return result;
    }

    private boolean applyRemoteProject(
            int localUserId,
            RemoteProjectSnapshot remoteProject
    ) {
        long createdAt = normalizedCreatedAt(remoteProject);
        long updatedAt = Math.max(createdAt, remoteProject.getUpdatedAt());
        long deletedAt = remoteProject.isDeleted()
                ? Math.max(createdAt, remoteProject.getDeletedAt())
                : 0L;
        updatedAt = Math.max(updatedAt, deletedAt);
        return projectDao.upsertProjectFromRemote(
                localUserId,
                remoteProject.getStableId(),
                remoteProject.getStableId(),
                remoteProject.getTitle(),
                remoteProject.getMembers(),
                ProjectStatus.normalize(remoteProject.getStatus()),
                remoteProject.getProgress(),
                createdAt,
                updatedAt,
                deletedAt
        ) != -1;
    }

    private boolean applyRemoteTask(
            int localUserId,
            RemoteTaskSnapshot remoteTask
    ) {
        int localProjectId = projectDao.getProjectIdByStableId(
                remoteTask.getProjectStableId(),
                localUserId
        );
        boolean liveParentAvailable = localProjectId > 0
                && projectDao.getProjectById(localProjectId, localUserId) != null;
        if (!remoteTask.isDeleted() && !liveParentAvailable) {
            logFailure("remote_task_missing_project");
            return false;
        }
        long createdAt = normalizedCreatedAt(remoteTask);
        long updatedAt = Math.max(createdAt, remoteTask.getUpdatedAt());
        long deletedAt = remoteTask.isDeleted()
                ? Math.max(createdAt, remoteTask.getDeletedAt())
                : 0L;
        updatedAt = Math.max(updatedAt, deletedAt);
        return taskDao.upsertTaskFromRemoteDuringBulkSync(
                localUserId,
                remoteTask.getStableId(),
                remoteTask.getStableId(),
                localProjectId,
                remoteTask.getProjectStableId(),
                remoteTask.getTitle(),
                remoteTask.getSquad(),
                TaskStatus.normalize(remoteTask.getStatus()),
                remoteTask.getDueDate(),
                TaskPriority.normalize(remoteTask.getPriority()),
                remoteTask.getAssignee(),
                createdAt,
                updatedAt,
                deletedAt
        ) != -1;
    }

    private RemoteProjectSnapshot toRemoteProject(Project project, String uid) {
        return new RemoteProjectSnapshot(
                project.getStableId(),
                uid,
                project.getTitle(),
                project.getMembers(),
                ProjectStatus.normalize(project.getStatus()),
                project.getProgress(),
                positiveTimestamp(project.getCreatedAt()),
                positiveTimestamp(project.getUpdatedAt()),
                Math.max(0L, project.getDeletedAt()),
                false
        );
    }

    private RemoteTaskSnapshot toRemoteTask(Task task, String uid) {
        return new RemoteTaskSnapshot(
                task.getStableId(),
                uid,
                task.getProjectStableId(),
                task.getTitle(),
                task.getSquad(),
                TaskStatus.normalize(task.getStatus()),
                task.getDueDate(),
                TaskPriority.normalize(task.getPriority()),
                task.getAssignee(),
                positiveTimestamp(task.getCreatedAt()),
                positiveTimestamp(task.getUpdatedAt()),
                Math.max(0L, task.getDeletedAt()),
                false
        );
    }

    private SyncConflictResolver.Resolution resolve(
            Project local,
            RemoteProjectSnapshot remoteProject
    ) {
        if (local == null) {
            return remoteProject == null
                    ? SyncConflictResolver.Resolution.NO_ACTION
                    : SyncConflictResolver.Resolution.APPLY_REMOTE;
        }
        if (remoteProject == null) {
            return SyncConflictResolver.Resolution.UPLOAD_LOCAL;
        }
        return SyncConflictResolver.resolve(
                local.getStableId(),
                local.getUpdatedAt(),
                local.getDeletedAt(),
                remoteProject.getUpdatedAt(),
                remoteProject.getDeletedAt()
        );
    }

    private SyncConflictResolver.Resolution resolve(
            Task local,
            RemoteTaskSnapshot remoteTask
    ) {
        if (local == null) {
            return remoteTask == null
                    ? SyncConflictResolver.Resolution.NO_ACTION
                    : SyncConflictResolver.Resolution.APPLY_REMOTE;
        }
        if (remoteTask == null) {
            return SyncConflictResolver.Resolution.UPLOAD_LOCAL;
        }
        return SyncConflictResolver.resolve(
                local.getStableId(),
                local.getUpdatedAt(),
                local.getDeletedAt(),
                remoteTask.getUpdatedAt(),
                remoteTask.getDeletedAt()
        );
    }

    private boolean sameProjectContent(
            Project local,
            RemoteProjectSnapshot remoteProject
    ) {
        return safe(local.getTitle()).equals(remoteProject.getTitle())
                && local.getMembers() == remoteProject.getMembers()
                && ProjectStatus.normalize(local.getStatus()).equals(
                ProjectStatus.normalize(remoteProject.getStatus()))
                && local.getProgress() == remoteProject.getProgress()
                && local.getCreatedAt() == remoteProject.getCreatedAt()
                && local.getDeletedAt() == remoteProject.getDeletedAt();
    }

    private boolean sameTaskContent(Task local, RemoteTaskSnapshot remoteTask) {
        return safe(local.getProjectStableId()).equals(
                remoteTask.getProjectStableId())
                && safe(local.getTitle()).equals(remoteTask.getTitle())
                && safe(local.getSquad()).equals(remoteTask.getSquad())
                && TaskStatus.normalize(local.getStatus()).equals(
                TaskStatus.normalize(remoteTask.getStatus()))
                && safe(local.getDueDate()).equals(remoteTask.getDueDate())
                && TaskPriority.normalize(local.getPriority()).equals(
                TaskPriority.normalize(remoteTask.getPriority()))
                && safe(local.getAssignee()).equals(remoteTask.getAssignee())
                && local.getCreatedAt() == remoteTask.getCreatedAt()
                && local.getDeletedAt() == remoteTask.getDeletedAt();
    }

    private Map<String, RemoteProjectSnapshot> indexRemoteProjects(
            List<RemoteProjectSnapshot> projects
    ) {
        Map<String, RemoteProjectSnapshot> indexed = new HashMap<>();
        for (RemoteProjectSnapshot project : projects) {
            RemoteProjectSnapshot previous = indexed.get(project.getStableId());
            if (previous == null || project.getUpdatedAt() > previous.getUpdatedAt()) {
                indexed.put(project.getStableId(), project);
            }
        }
        return indexed;
    }

    private Map<String, RemoteTaskSnapshot> indexRemoteTasks(
            List<RemoteTaskSnapshot> tasks
    ) {
        Map<String, RemoteTaskSnapshot> indexed = new HashMap<>();
        for (RemoteTaskSnapshot task : tasks) {
            RemoteTaskSnapshot previous = indexed.get(task.getStableId());
            if (previous == null || task.getUpdatedAt() > previous.getUpdatedAt()) {
                indexed.put(task.getStableId(), task);
            }
        }
        return indexed;
    }

    private Map<String, Project> indexLocalProjects(List<Project> projects) {
        Map<String, Project> indexed = new HashMap<>();
        for (Project project : projects) {
            indexed.put(project.getStableId(), project);
        }
        return indexed;
    }

    private Map<String, Task> indexLocalTasks(List<Task> tasks) {
        Map<String, Task> indexed = new HashMap<>();
        for (Task task : tasks) {
            indexed.put(task.getStableId(), task);
        }
        return indexed;
    }

    private Project findProjectByStableId(List<Project> projects, String stableId) {
        for (Project project : projects) {
            if (stableId.equals(project.getStableId())) {
                return project;
            }
        }
        return null;
    }

    private Task findTaskByStableId(List<Task> tasks, String stableId) {
        for (Task task : tasks) {
            if (stableId.equals(task.getStableId())) {
                return task;
            }
        }
        return null;
    }

    private boolean hasMatchingIdentity(int localUserId, String expectedUid) {
        return localUserId != -1
                && expectedUid != null
                && !expectedUid.trim().isEmpty()
                && expectedUid.equals(remote.getCurrentUid())
                && userDao.userMatchesFirebaseUid(localUserId, expectedUid);
    }

    private void verifyIdentityStillCurrent(int localUserId, String uid)
            throws AuthenticationChangedException {
        if (!hasMatchingIdentity(localUserId, uid)) {
            throw new AuthenticationChangedException();
        }
    }

    private boolean isNetworkAvailable() {
        return networkStatusProvider.isNetworkAvailable();
    }

    private static NetworkStatusProvider systemNetworkProvider(Context context) {
        Context appContext = context.getApplicationContext();
        return () -> systemNetworkAvailable(appContext);
    }

    private static boolean systemNetworkAvailable(Context appContext) {
        ConnectivityManager manager = (ConnectivityManager)
                appContext.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager == null) {
            return false;
        }
        Network network = manager.getActiveNetwork();
        if (network == null) {
            return false;
        }
        NetworkCapabilities capabilities =
                manager.getNetworkCapabilities(network);
        return capabilities != null
                && capabilities.hasCapability(
                NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    private boolean isTerminalForCurrentRun(RemoteDataException exception) {
        return exception.getReason() == RemoteDataException.Reason.OFFLINE
                || exception.getReason() == RemoteDataException.Reason.TIMEOUT
                || exception.getReason()
                == RemoteDataException.Reason.UNAUTHENTICATED
                || exception.getReason()
                == RemoteDataException.Reason.PERMISSION_DENIED;
    }

    private String remoteDiagnostic(RemoteDataException exception) {
        switch (exception.getReason()) {
            case OFFLINE:
                return "offline";
            case UNAUTHENTICATED:
                return "authentication_required";
            case PERMISSION_DENIED:
                return "permission_denied";
            case TIMEOUT:
                return "timeout";
            case FAILED:
            default:
                return "remote_failure";
        }
    }

    private int remainingAfter(List<?> all, BatchResult result) {
        return Math.max(0, all.size() - result.succeeded - result.failed);
    }

    private String firstDiagnostic(String current, String next) {
        return current == null || current.isEmpty() ? safe(next) : current;
    }

    private long normalizedCreatedAt(RemoteProjectSnapshot project) {
        if (project.getCreatedAt() > 0L) {
            return project.getCreatedAt();
        }
        if (project.getUpdatedAt() > 0L) {
            return project.getUpdatedAt();
        }
        return System.currentTimeMillis();
    }

    private long normalizedCreatedAt(RemoteTaskSnapshot task) {
        if (task.getCreatedAt() > 0L) {
            return task.getCreatedAt();
        }
        if (task.getUpdatedAt() > 0L) {
            return task.getUpdatedAt();
        }
        return System.currentTimeMillis();
    }

    private long positiveTimestamp(long value) {
        return value > 0L ? value : System.currentTimeMillis();
    }

    private long nextTimestamp(long first, long second) {
        long maximum = Math.max(first, second);
        long now = System.currentTimeMillis();
        return now > maximum ? now : maximum + 1L;
    }

    private String safe(String value) {
        return value == null ? "" : value;
    }

    private void logFailure(String diagnostic) {
        // Deliberately exclude exception messages, UIDs, emails, document
        // values, and authentication material from logs.
        Log.w(TAG, "Synchronization diagnostic: " + diagnostic);
    }

    private static final class ProjectUpload {
        final Project local;
        final RemoteProjectSnapshot remote;

        ProjectUpload(Project local, RemoteProjectSnapshot remote) {
            this.local = local;
            this.remote = remote;
        }
    }

    private static final class TaskUpload {
        final Task local;
        final RemoteTaskSnapshot remote;

        TaskUpload(Task local, RemoteTaskSnapshot remote) {
            this.local = local;
            this.remote = remote;
        }
    }

    private static final class BatchResult {
        int succeeded;
        int failed;
        String diagnostic = "";
    }

    private static final class AuthenticationChangedException extends Exception {
    }
}
