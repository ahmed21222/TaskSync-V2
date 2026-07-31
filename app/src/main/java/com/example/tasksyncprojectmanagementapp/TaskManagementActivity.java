package com.example.tasksyncprojectmanagementapp;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.airbnb.lottie.LottieAnimationView;
import com.example.tasksyncprojectmanagementapp.data.repository.RepositoryCallback;
import com.example.tasksyncprojectmanagementapp.data.repository.SyncRepository;
import com.example.tasksyncprojectmanagementapp.data.repository.TaskRepository;
import com.example.tasksyncprojectmanagementapp.sync.SyncScheduler;
import com.example.tasksyncprojectmanagementapp.sync.SyncState;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;
import com.example.tasksyncprojectmanagementapp.util.AnimationPolicy;
import com.example.tasksyncprojectmanagementapp.util.TaskSyncAnimations;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class TaskManagementActivity extends AppCompatActivity
        implements ProjectTaskRecyclerAdapter.OnTaskInteractionListener {

    private RecyclerView rvTasks;
    private View tvEmptyTasks;
    private TextView tvEmptyTasksTitle;
    private TextView tvEmptyTasksSubtitle;
    private LottieAnimationView emptyTasksAnimation;
    private TextView tvSyncStatus;
    private ProjectTaskRecyclerAdapter taskAdapter;
    private List<Task> taskList = new ArrayList<>();
    private TaskRepository taskRepository;
    private AppExecutors.Cancellation activeOperation;
    private int userId;
    private LinearLayout navDashboard;
    private LinearLayout navCalendar;
    private EditText etSearchTasks;
    private ImageView ivProfile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_task_management);

        taskRepository = new TaskRepository(this);
        userId = new SessionManager(this).getUserId();

        rvTasks = findViewById(R.id.rvTasks);
        tvEmptyTasks = findViewById(R.id.tvEmptyTasks);
        tvSyncStatus = findViewById(R.id.tvSyncStatus);
        navDashboard = findViewById(R.id.navDashboard);
        navCalendar = findViewById(R.id.navCalendar);
        etSearchTasks = findViewById(R.id.etSearchTasks);
        ivProfile = findViewById(R.id.ivProfile);
        tvEmptyTasksTitle = findViewById(R.id.tvEmptyStateTitle);
        tvEmptyTasksSubtitle = findViewById(R.id.tvEmptyStateSubtitle);
        emptyTasksAnimation = findViewById(R.id.emptyStateAnimation);
        emptyTasksAnimation.setAnimation(R.raw.empty_tasks_animation);

        taskAdapter = new ProjectTaskRecyclerAdapter(this);
        rvTasks.setLayoutManager(new LinearLayoutManager(this));
        rvTasks.setAdapter(taskAdapter);
        TaskSyncAnimations.configureRecyclerView(rvTasks);
        TaskSyncAnimations.applyPressAnimation(findViewById(R.id.btnAddTasks));

        ivProfile.setOnClickListener(v ->
                startActivity(new Intent(this, ProfileActivity.class)));

        etSearchTasks.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                filterTasks(s.toString());
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        navDashboard.setOnClickListener(v -> {
            Intent intent = new Intent(this, ProjectListActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
        });
        navCalendar.setOnClickListener(v ->
                startActivity(new Intent(this, CalendarActivity.class)));
        findViewById(R.id.btnAddTasks).setOnClickListener(v ->
                startActivity(new Intent(this, AddTaskActivity.class)));

        getSupportFragmentManager().setFragmentResultListener(
                TaskActionFragment.RESULT_KEY,
                this,
                (requestKey, result) -> {
                    if (result.getBoolean(TaskActionFragment.RESULT_CHANGED, false)) {
                        refreshTaskList();
                    }
                }
        );
        observeSynchronization();
        refreshTaskList();
    }

    private void filterTasks(String query) {
        String normalizedQuery = query.toLowerCase(Locale.getDefault()).trim();
        List<Task> filtered = new ArrayList<>();
        for (Task task : taskList) {
            if (safe(task.getTitle()).toLowerCase(Locale.getDefault()).contains(normalizedQuery)
                    || safe(task.getProjectTitle()).toLowerCase(Locale.getDefault())
                    .contains(normalizedQuery)
                    || StatusDisplay.taskLabel(this, task.getStatus())
                    .toLowerCase(Locale.getDefault())
                    .contains(normalizedQuery)) {
                filtered.add(task);
            }
        }
        showTasks(filtered);
    }

    private void refreshTaskList() {
        if (userId == -1) {
            finish();
            return;
        }
        cancelActiveOperation();
        activeOperation = taskRepository.getTasksAsync(
                userId,
                new RepositoryCallback<List<Task>>() {
                    @Override
                    public void onSuccess(List<Task> tasks) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        taskList = tasks == null ? new ArrayList<>() : tasks;
                        filterTasks(etSearchTasks == null
                                ? ""
                                : etSearchTasks.getText().toString());
                    }

                    @Override
                    public void onError() {
                        if (!isFinishing() && !isDestroyed()) {
                            Toast.makeText(
                                    TaskManagementActivity.this,
                                    R.string.unable_to_load_tasks,
                                    Toast.LENGTH_LONG
                            ).show();
                        }
                    }
                }
        );
    }

    private void showTasks(List<Task> tasks) {
        taskAdapter.submitList(tasks);
        boolean isEmpty = AnimationPolicy.shouldShowEmptyState(tasks.size());
        if (isEmpty) {
            boolean hasNoTasks = taskList.isEmpty();
            tvEmptyTasksTitle.setText(hasNoTasks
                    ? R.string.no_tasks_currently
                    : R.string.no_tasks_found);
            tvEmptyTasksSubtitle.setVisibility(hasNoTasks ? View.VISIBLE : View.GONE);
            if (hasNoTasks) {
                tvEmptyTasksSubtitle.setText(R.string.add_first_task_to_begin);
            }
            TaskSyncAnimations.playLottie(emptyTasksAnimation);
        } else {
            TaskSyncAnimations.stopLottie(emptyTasksAnimation);
        }
        tvEmptyTasks.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        rvTasks.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    private void showDeleteConfirmDialog(Task task) {
        DialogVisuals.showDestructive(
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.delete_task)
                .setMessage(R.string.delete_task_confirmation)
                .setPositiveButton(R.string.delete, (dialog, which) -> deleteTask(task.getId()))
                .setNegativeButton(R.string.cancel, null)
        );
    }

    private void deleteTask(int taskId) {
        cancelActiveOperation();
        activeOperation = taskRepository.deleteAsync(
                taskId,
                userId,
                new RepositoryCallback<Boolean>() {
                    @Override
                    public void onSuccess(Boolean deleted) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (!Boolean.TRUE.equals(deleted)) {
                            showDeleteFailure();
                            return;
                        }
                        Toast.makeText(
                                TaskManagementActivity.this,
                                R.string.task_deleted,
                                Toast.LENGTH_SHORT
                        ).show();
                        SyncScheduler.requestImmediate(TaskManagementActivity.this);
                        TaskNotificationScheduler.requestImmediateCheck(
                                TaskManagementActivity.this
                        );
                        refreshTaskList();
                    }

                    @Override
                    public void onError() {
                        showDeleteFailure();
                    }
                }
        );
    }

    private void showDeleteFailure() {
        if (!isFinishing() && !isDestroyed()) {
            Toast.makeText(this, R.string.unable_to_delete_task, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onTaskClick(Task task) {
        String tag = "edit_task";
        if (getSupportFragmentManager().findFragmentByTag(tag) == null) {
            TaskActionFragment.newEditInstance(task.getId())
                    .show(getSupportFragmentManager(), tag);
        }
    }

    @Override
    public void onTaskLongClick(Task task) {
        showDeleteConfirmDialog(task);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (taskRepository != null) {
            refreshTaskList();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (emptyTasksAnimation != null
                && tvEmptyTasks != null
                && tvEmptyTasks.getVisibility() == View.VISIBLE) {
            TaskSyncAnimations.playLottie(emptyTasksAnimation);
        }
    }

    @Override
    protected void onStop() {
        if (emptyTasksAnimation != null) {
            TaskSyncAnimations.stopLottie(emptyTasksAnimation);
        }
        super.onStop();
    }

    private void observeSynchronization() {
        SyncRepository.getInstance(this).getState().observe(this, state -> {
            if (state.getPhase() == SyncState.Phase.SYNCING) {
                SyncStatusUi.showSyncing(tvSyncStatus);
            } else if (state.getPhase() == SyncState.Phase.FINISHED) {
                SyncStatusUi.showResult(tvSyncStatus, state.getResult());
                if (state.getResult().isSuccessful()
                        || state.getResult().getDownloadedRecords() > 0) {
                    refreshTaskList();
                }
            }
        });
    }

    private void cancelActiveOperation() {
        if (activeOperation != null) {
            activeOperation.cancel();
            activeOperation = null;
        }
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    @Override
    protected void onDestroy() {
        cancelActiveOperation();
        if (emptyTasksAnimation != null) {
            TaskSyncAnimations.stopLottie(emptyTasksAnimation);
        }
        if (taskRepository != null) {
            taskRepository.close();
            taskRepository = null;
        }
        super.onDestroy();
    }
}
