package com.example.tasksyncprojectmanagementapp.data.remote;

import com.example.tasksyncprojectmanagementapp.domain.ProjectStatus;
import com.example.tasksyncprojectmanagementapp.domain.ValidationUtils;
import com.example.tasksyncprojectmanagementapp.domain.TaskPriority;
import com.example.tasksyncprojectmanagementapp.domain.TaskStatus;
import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.firebase.FirebaseNetworkException;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.FirebaseFirestoreException;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.firestore.Source;
import com.google.firebase.firestore.Transaction;
import com.google.firebase.firestore.WriteBatch;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Blocking Firestore adapter intended for repository/Worker background
 * threads. No Activity, Fragment, or View is retained.
 */
public final class FirestoreService implements RemoteSyncDataSource {

    /**
     * Canonical shape of {@code users/{uid}} used only while coordinating authentication.
     */
    public static final class UserProfile {
        public static final String SETUP_PENDING = "pending";
        public static final String SETUP_COMPLETE = "complete";
        public static final String SETUP_REQUIRES_ATTENTION = "requires_attention";

        private final boolean exists;
        private final String uid;
        private final String fullName;
        private final String email;
        private final String phone;
        private final String username;
        private final long createdAt;
        private final long updatedAt;
        private final String accountSetupStatus;

        public UserProfile(
                boolean exists,
                String uid,
                String fullName,
                String email,
                String phone,
                String username,
                long createdAt,
                long updatedAt,
                String accountSetupStatus
        ) {
            this.exists = exists;
            this.uid = valueOrEmpty(uid);
            this.fullName = valueOrEmpty(fullName);
            this.email = valueOrEmpty(email);
            this.phone = valueOrEmpty(phone);
            this.username = valueOrEmpty(username);
            this.createdAt = Math.max(0L, createdAt);
            this.updatedAt = Math.max(0L, updatedAt);
            this.accountSetupStatus = valueOrEmpty(accountSetupStatus);
        }

        public static UserProfile missing() {
            return new UserProfile(false, "", "", "", "", "", 0L, 0L, "");
        }

        public boolean exists() {
            return exists;
        }

        public String getUid() {
            return uid;
        }

        public String getFullName() {
            return fullName;
        }

        public String getEmail() {
            return email;
        }

        public String getPhone() {
            return phone;
        }

        public String getUsername() {
            return username;
        }

        public long getCreatedAt() {
            return createdAt;
        }

        public long getUpdatedAt() {
            return updatedAt;
        }

        public String getAccountSetupStatus() {
            return accountSetupStatus;
        }

        private static String valueOrEmpty(String value) {
            return value == null ? "" : value.trim();
        }
    }

    public static final class ProfileIntegrityException extends RuntimeException {
        public ProfileIntegrityException(String diagnosticCode) {
            super(diagnosticCode);
        }
    }

    public static final String COLLECTION_USERS = "users";
    public static final String COLLECTION_PROJECTS = "projects";
    public static final String COLLECTION_TASKS = "tasks";
    private static final String REMOTE_SYNCED = "synced";
    private static final long REQUEST_TIMEOUT_SECONDS = 30L;
    private static final long MAX_TIMESTAMP = 253_402_300_799_999L;
    private static final int PROFILE_FIELD_COUNT = 8;

    private final FirebaseAuth firebaseAuth;
    private final FirebaseFirestore firestore;

    public FirestoreService() {
        this(FirebaseAuth.getInstance(), FirebaseFirestore.getInstance());
    }

    FirestoreService(FirebaseAuth firebaseAuth, FirebaseFirestore firestore) {
        this.firebaseAuth = firebaseAuth;
        this.firestore = firestore;
    }

    @Override
    public String getCurrentUid() {
        FirebaseUser user = firebaseAuth.getCurrentUser();
        return user == null ? null : user.getUid();
    }

    /**
     * Reads the canonical user profile from the server rather than a stale local cache.
     */
    public UserProfile fetchUserProfile(String uid) throws Exception {
        DocumentSnapshot snapshot = await(profileReference(uid).get(Source.SERVER));
        return snapshot.exists()
                ? toUserProfile(snapshot)
                : UserProfile.missing();
    }

    /**
     * Creates or repairs {@code users/{uid}} without duplicating identical writes.
     */
    public UserProfile ensureUserProfile(
            FirebaseAuthService.UserIdentity identity,
            UserProfile desired,
            String setupStatus
    ) throws Exception {
        if (identity == null || identity.getUid().isEmpty() || identity.getEmail().isEmpty()) {
            throw new FirebaseAuthService.UnauthenticatedException();
        }
        if (!isSetupStatus(setupStatus)) {
            throw new IllegalArgumentException("invalid account setup status");
        }

        DocumentReference reference = profileReference(identity.getUid());
        Task<UserProfile> transactionTask = firestore.runTransaction(
                transaction -> createOrRepairProfile(
                        transaction,
                        reference,
                        identity,
                        desired == null ? UserProfile.missing() : desired,
                        setupStatus
                )
        );
        return await(transactionTask);
    }

    private static UserProfile createOrRepairProfile(
            Transaction transaction,
            DocumentReference reference,
            FirebaseAuthService.UserIdentity identity,
            UserProfile desired,
            String setupStatus
    ) throws FirebaseFirestoreException, ProfileIntegrityException {
        DocumentSnapshot existing = transaction.get(reference);
        long now = System.currentTimeMillis();

        if (existing.exists() && existing.contains("uid")) {
            Object existingUid = existing.get("uid");
            if (!(existingUid instanceof String)
                    || !identity.getUid().equals(((String) existingUid).trim())) {
                throw new ProfileIntegrityException("profile_uid_mismatch");
            }
        }

        long createdAt = now;
        if (existing.exists() && existing.contains("createdAt")) {
            long legacyCreatedAt = validPositiveTimestamp(existing.get("createdAt"));
            if (legacyCreatedAt > 0L) {
                createdAt = legacyCreatedAt;
            }
        }

        long oldUpdatedAt = 0L;
        if (existing.exists() && existing.contains("updatedAt")) {
            oldUpdatedAt = validPositiveTimestamp(existing.get("updatedAt"));
        }

        String existingName = trimmedStringValue(existing, "fullName");
        String existingPhone = trimmedStringValue(existing, "phone");
        String existingUsername = trimmedStringValue(existing, "username");
        String fullName = firstNonBlank(
                desired.getFullName(),
                existingName,
                usernameFromEmail(identity.getEmail())
        );
        String phone = desired.exists() ? desired.getPhone() : existingPhone;
        String username = firstNonBlank(
                desired.getUsername(),
                existingUsername,
                usernameFromEmail(identity.getEmail())
        );

        validateProfileFields(fullName, identity.getEmail(), phone, username);
        long updatedAt = oldUpdatedAt;

        Map<String, Object> profile = new HashMap<>();
        profile.put("uid", identity.getUid());
        profile.put("fullName", fullName);
        profile.put("email", identity.getEmail());
        profile.put("phone", phone);
        profile.put("username", username);
        profile.put("createdAt", createdAt);
        profile.put("updatedAt", updatedAt);
        profile.put("accountSetupStatus", setupStatus);

        if (matchesCanonicalProfile(existing, profile)) {
            return new UserProfile(
                    true,
                    identity.getUid(),
                    fullName,
                    identity.getEmail(),
                    phone,
                    username,
                    createdAt,
                    updatedAt,
                    setupStatus
            );
        }
        long afterOldVersion = oldUpdatedAt >= MAX_TIMESTAMP
                ? MAX_TIMESTAMP
                : oldUpdatedAt + 1L;
        updatedAt = Math.max(now, Math.max(createdAt, afterOldVersion));
        profile.put("updatedAt", updatedAt);
        transaction.set(reference, profile);
        return new UserProfile(
                true,
                identity.getUid(),
                fullName,
                identity.getEmail(),
                phone,
                username,
                createdAt,
                updatedAt,
                setupStatus
        );
    }

    @Override
    public List<RemoteProjectSnapshot> fetchProjects(String uid)
            throws RemoteDataException {
        verifyAuthenticatedUid(uid);
        try {
            QuerySnapshot snapshot = Tasks.await(
                    userDocument(uid).collection(COLLECTION_PROJECTS)
                            .get(Source.SERVER),
                    REQUEST_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
            );
            List<RemoteProjectSnapshot> projects = new ArrayList<>();
            for (DocumentSnapshot document : snapshot.getDocuments()) {
                projects.add(toProject(document, uid));
            }
            return projects;
        } catch (Exception exception) {
            throw mapException(exception);
        }
    }

    @Override
    public List<RemoteTaskSnapshot> fetchTasks(String uid)
            throws RemoteDataException {
        verifyAuthenticatedUid(uid);
        try {
            QuerySnapshot snapshot = Tasks.await(
                    userDocument(uid).collection(COLLECTION_TASKS)
                            .get(Source.SERVER),
                    REQUEST_TIMEOUT_SECONDS,
                    TimeUnit.SECONDS
            );
            List<RemoteTaskSnapshot> tasks = new ArrayList<>();
            for (DocumentSnapshot document : snapshot.getDocuments()) {
                tasks.add(toTask(document, uid));
            }
            return tasks;
        } catch (Exception exception) {
            throw mapException(exception);
        }
    }

    /**
     * Commits one already-bounded project batch. The caller owns chunking and
     * only marks matching local snapshots synced after this method returns.
     */
    @Override
    public void writeProjects(String uid, List<RemoteProjectSnapshot> projects)
            throws RemoteDataException {
        verifyAuthenticatedUid(uid);
        if (projects == null || projects.isEmpty()) {
            return;
        }
        WriteBatch batch = firestore.batch();
        for (RemoteProjectSnapshot project : projects) {
            batch.set(
                    userDocument(uid).collection(COLLECTION_PROJECTS)
                            .document(project.getStableId()),
                    projectValues(project)
            );
        }
        awaitBatch(batch);
    }

    /**
     * Commits one already-bounded task batch. The caller owns chunking and
     * only marks matching local snapshots synced after this method returns.
     */
    @Override
    public void writeTasks(String uid, List<RemoteTaskSnapshot> tasks)
            throws RemoteDataException {
        verifyAuthenticatedUid(uid);
        if (tasks == null || tasks.isEmpty()) {
            return;
        }
        WriteBatch batch = firestore.batch();
        for (RemoteTaskSnapshot task : tasks) {
            batch.set(
                    userDocument(uid).collection(COLLECTION_TASKS)
                            .document(task.getStableId()),
                    taskValues(task)
            );
        }
        awaitBatch(batch);
    }

    private void awaitBatch(WriteBatch batch) throws RemoteDataException {
        try {
            Tasks.await(batch.commit(), REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception exception) {
            throw mapException(exception);
        }
    }

    private RemoteProjectSnapshot toProject(DocumentSnapshot document, String uid) {
        // The document path is the authoritative cross-device identity. Legacy
        // payload IDs are canonicalized in place instead of spawning a duplicate.
        String stableId = document.getId();
        String storedOwnerUid = document.getString("ownerUid");
        String ownerUid = uid;
        String rawTitle = stringValue(document, "title");
        String title = rawTitle.trim();
        String rawStatus = stringValue(document, "status");
        String status = ProjectStatus.normalize(rawStatus);
        int members = boundedInt(document, "members", 0, 10_000);
        int progress = boundedInt(document, "progress", 0, 100);
        long createdAt = longValue(document, "createdAt");
        long updatedAt = longValue(document, "updatedAt");
        long deletedAt = Math.max(0L, nullableLongValue(document, "deletedAt"));
        boolean canonicalWriteRequired =
                document.getData().size() != 10
                        || !document.contains("stableId")
                        || !stableId.equals(document.getString("stableId"))
                        || !document.contains("ownerUid")
                        || !uid.equals(storedOwnerUid)
                        || !document.contains("title")
                        || !document.contains("members")
                        || !document.contains("status")
                        || !document.contains("progress")
                        || !document.contains("createdAt")
                        || !document.contains("updatedAt")
                        || !document.contains("deletedAt")
                        || !rawTitle.equals(title)
                        || title.isEmpty()
                        || title.length() > 200
                        || !isCanonicalInteger(document, "members", 0, 10_000)
                        || !rawStatus.equals(status)
                        || !isCanonicalInteger(document, "progress", 0, 100)
                        || !isCanonicalPositiveTimestamp(document, "createdAt")
                        || !isCanonicalPositiveTimestamp(document, "updatedAt")
                        || !isCanonicalDeletedAt(document)
                        || !REMOTE_SYNCED.equals(document.getString("syncStatus"))
                        || createdAt <= 0L
                        || updatedAt <= 0L;
        return new RemoteProjectSnapshot(
                stableId,
                ownerUid,
                title,
                members,
                status,
                progress,
                createdAt,
                updatedAt,
                deletedAt,
                canonicalWriteRequired
        );
    }

    private RemoteTaskSnapshot toTask(DocumentSnapshot document, String uid) {
        String stableId = document.getId();
        String storedOwnerUid = document.getString("ownerUid");
        String ownerUid = uid;
        String rawProjectId = stringValue(document, "projectId");
        String projectId = rawProjectId.trim();
        String rawTitle = stringValue(document, "title");
        String title = rawTitle.trim();
        String rawSquad = stringValue(document, "squad");
        String squad = rawSquad.trim();
        String rawStatus = stringValue(document, "status");
        String status = TaskStatus.normalize(rawStatus);
        String rawDueDate = stringValue(document, "dueDate");
        String dueDate = rawDueDate.trim();
        String rawPriority = stringValue(document, "priority");
        String priority = TaskPriority.normalize(rawPriority);
        String rawAssignee = stringValue(document, "assignee");
        String assignee = rawAssignee.trim();
        long createdAt = longValue(document, "createdAt");
        long updatedAt = longValue(document, "updatedAt");
        long deletedAt = Math.max(0L, nullableLongValue(document, "deletedAt"));
        boolean canonicalWriteRequired =
                document.getData().size() != 14
                        || !document.contains("stableId")
                        || !stableId.equals(document.getString("stableId"))
                        || !document.contains("ownerUid")
                        || !uid.equals(storedOwnerUid)
                        || !document.contains("projectId")
                        || !document.contains("title")
                        || !document.contains("squad")
                        || !document.contains("status")
                        || !document.contains("dueDate")
                        || !document.contains("priority")
                        || !document.contains("assignee")
                        || !document.contains("createdAt")
                        || !document.contains("updatedAt")
                        || !document.contains("deletedAt")
                        || !rawProjectId.equals(projectId)
                        || !ValidationUtils.isValidStableId(projectId)
                        || !rawTitle.equals(title)
                        || title.isEmpty()
                        || title.length() > 200
                        || !rawSquad.equals(squad)
                        || squad.length() > 120
                        || !rawStatus.equals(status)
                        || !rawDueDate.equals(dueDate)
                        || dueDate.length() > 64
                        || (deletedAt == 0L
                        && !ValidationUtils.isIsoDate(dueDate))
                        || !rawPriority.equals(priority)
                        || !rawAssignee.equals(assignee)
                        || assignee.length() > 120
                        || !isCanonicalPositiveTimestamp(document, "createdAt")
                        || !isCanonicalPositiveTimestamp(document, "updatedAt")
                        || !isCanonicalDeletedAt(document)
                        || !REMOTE_SYNCED.equals(document.getString("syncStatus"))
                        || createdAt <= 0L
                        || updatedAt <= 0L;
        return new RemoteTaskSnapshot(
                stableId,
                ownerUid,
                projectId,
                title,
                squad,
                status,
                dueDate,
                priority,
                assignee,
                createdAt,
                updatedAt,
                deletedAt,
                canonicalWriteRequired
        );
    }

    private Map<String, Object> projectValues(RemoteProjectSnapshot project) {
        Map<String, Object> values = new HashMap<>();
        values.put("stableId", project.getStableId());
        values.put("ownerUid", project.getOwnerUid());
        values.put("title", project.getTitle());
        values.put("members", project.getMembers());
        values.put("status", project.getStatus());
        values.put("progress", project.getProgress());
        values.put("createdAt", project.getCreatedAt());
        values.put("updatedAt", project.getUpdatedAt());
        values.put("deletedAt", project.isDeleted() ? project.getDeletedAt() : null);
        values.put("syncStatus", REMOTE_SYNCED);
        return values;
    }

    private Map<String, Object> taskValues(RemoteTaskSnapshot task) {
        Map<String, Object> values = new HashMap<>();
        values.put("stableId", task.getStableId());
        values.put("ownerUid", task.getOwnerUid());
        values.put("projectId", task.getProjectStableId());
        values.put("title", task.getTitle());
        values.put("squad", task.getSquad());
        values.put("status", task.getStatus());
        values.put("dueDate", task.getDueDate());
        values.put("priority", task.getPriority());
        values.put("assignee", task.getAssignee());
        values.put("createdAt", task.getCreatedAt());
        values.put("updatedAt", task.getUpdatedAt());
        values.put("deletedAt", task.isDeleted() ? task.getDeletedAt() : null);
        values.put("syncStatus", REMOTE_SYNCED);
        return values;
    }

    private DocumentReference profileReference(String uid) {
        if (uid == null || uid.trim().isEmpty()) {
            throw new IllegalArgumentException("uid is required");
        }
        return userDocument(uid.trim());
    }

    private DocumentReference userDocument(String uid) {
        return firestore.collection(COLLECTION_USERS).document(uid);
    }

    private static UserProfile toUserProfile(DocumentSnapshot snapshot) {
        return new UserProfile(
                true,
                trimmedStringValue(snapshot, "uid"),
                trimmedStringValue(snapshot, "fullName"),
                trimmedStringValue(snapshot, "email"),
                trimmedStringValue(snapshot, "phone"),
                trimmedStringValue(snapshot, "username"),
                nonNegativeNumber(snapshot.get("createdAt")),
                nonNegativeNumber(snapshot.get("updatedAt")),
                trimmedStringValue(snapshot, "accountSetupStatus")
        );
    }

    private static boolean matchesCanonicalProfile(
            DocumentSnapshot snapshot,
            Map<String, Object> expected
    ) {
        if (!snapshot.exists() || snapshot.getData() == null
                || snapshot.getData().size() != PROFILE_FIELD_COUNT) {
            return false;
        }
        for (Map.Entry<String, Object> entry : expected.entrySet()) {
            Object actual = snapshot.get(entry.getKey());
            Object wanted = entry.getValue();
            if (wanted instanceof Number) {
                if (!(actual instanceof Number)
                        || ((Number) actual).longValue() != ((Number) wanted).longValue()) {
                    return false;
                }
            } else if (!wanted.equals(actual)) {
                return false;
            }
        }
        return true;
    }

    private static void validateProfileFields(
            String name,
            String email,
            String phone,
            String username
    ) throws ProfileIntegrityException {
        if (name.isEmpty() || name.length() > 120
                || email.isEmpty() || email.length() > 320 || !email.contains("@")
                || phone.length() > 32 || username.length() > 64) {
            throw new ProfileIntegrityException("profile_field_invalid");
        }
    }

    private static long validPositiveTimestamp(Object value) {
        if (!(value instanceof Number)) {
            return 0L;
        }
        long timestamp = ((Number) value).longValue();
        return timestamp > 0L && timestamp <= MAX_TIMESTAMP ? timestamp : 0L;
    }

    private static long nonNegativeNumber(Object value) {
        return value instanceof Number ? Math.max(0L, ((Number) value).longValue()) : 0L;
    }

    private static String trimmedStringValue(DocumentSnapshot snapshot, String field) {
        Object value = snapshot.exists() ? snapshot.get(field) : null;
        return value instanceof String ? ((String) value).trim() : "";
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        }
        return "";
    }

    private static String usernameFromEmail(String email) {
        int separator = email.indexOf('@');
        return separator > 0 ? email.substring(0, separator) : email;
    }

    private static boolean isSetupStatus(String value) {
        return UserProfile.SETUP_PENDING.equals(value)
                || UserProfile.SETUP_COMPLETE.equals(value)
                || UserProfile.SETUP_REQUIRES_ATTENTION.equals(value);
    }

    private static <T> T await(Task<T> task) throws Exception {
        try {
            return Tasks.await(task, REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            if (cause instanceof Exception) {
                throw (Exception) cause;
            }
            throw new IllegalStateException("Firestore profile operation failed");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw exception;
        } catch (TimeoutException exception) {
            throw exception;
        }
    }

    private void verifyAuthenticatedUid(String expectedUid) throws RemoteDataException {
        FirebaseUser currentUser = firebaseAuth.getCurrentUser();
        if (currentUser == null || expectedUid == null
                || !expectedUid.equals(currentUser.getUid())) {
            throw new RemoteDataException(
                    RemoteDataException.Reason.UNAUTHENTICATED,
                    null
            );
        }
    }

    private RemoteDataException mapException(Exception exception) {
        Throwable cause = unwrap(exception);
        if (cause instanceof TimeoutException) {
            return new RemoteDataException(RemoteDataException.Reason.TIMEOUT, cause);
        }
        if (cause instanceof FirebaseNetworkException) {
            return new RemoteDataException(RemoteDataException.Reason.OFFLINE, cause);
        }
        if (cause instanceof FirebaseFirestoreException) {
            FirebaseFirestoreException firestoreException =
                    (FirebaseFirestoreException) cause;
            switch (firestoreException.getCode()) {
                case UNAVAILABLE:
                    return new RemoteDataException(
                            RemoteDataException.Reason.OFFLINE,
                            cause
                    );
                case DEADLINE_EXCEEDED:
                    return new RemoteDataException(
                            RemoteDataException.Reason.TIMEOUT,
                            cause
                    );
                case UNAUTHENTICATED:
                    return new RemoteDataException(
                            RemoteDataException.Reason.UNAUTHENTICATED,
                            cause
                    );
                case PERMISSION_DENIED:
                    return new RemoteDataException(
                            RemoteDataException.Reason.PERMISSION_DENIED,
                            cause
                    );
                default:
                    break;
            }
        }
        return new RemoteDataException(RemoteDataException.Reason.FAILED, cause);
    }

    private Throwable unwrap(Throwable throwable) {
        Throwable current = throwable;
        while ((current instanceof ExecutionException
                || current instanceof java.util.concurrent.CompletionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private String stringValue(DocumentSnapshot document, String field) {
        String value = document.getString(field);
        return value == null ? "" : value;
    }

    private long longValue(DocumentSnapshot document, String field) {
        Object value = document.get(field);
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }

    private long nullableLongValue(DocumentSnapshot document, String field) {
        if (!document.contains(field) || document.get(field) == null) {
            return 0L;
        }
        Object value = document.get(field);
        return value instanceof Number ? ((Number) value).longValue() : 0L;
    }

    private int boundedInt(
            DocumentSnapshot document,
            String field,
            int minimum,
            int maximum
    ) {
        Object rawValue = document.get(field);
        if (!(rawValue instanceof Number)) {
            return minimum;
        }
        long value = ((Number) rawValue).longValue();
        return (int) Math.max(minimum, Math.min(maximum, value));
    }

    private boolean isCanonicalInteger(
            DocumentSnapshot document,
            String field,
            long minimum,
            long maximum
    ) {
        Object value = document.get(field);
        return value instanceof Long
                && (Long) value >= minimum
                && (Long) value <= maximum;
    }

    private boolean isCanonicalPositiveTimestamp(
            DocumentSnapshot document,
            String field
    ) {
        Object value = document.get(field);
        return value instanceof Long && (Long) value > 0L;
    }

    private boolean isCanonicalDeletedAt(DocumentSnapshot document) {
        Object value = document.get("deletedAt");
        return value == null || (value instanceof Long && (Long) value > 0L);
    }
}
