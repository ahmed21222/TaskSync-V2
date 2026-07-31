package com.example.tasksyncprojectmanagementapp;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.tasksyncprojectmanagementapp.data.repository.ProjectRepository;
import com.example.tasksyncprojectmanagementapp.data.repository.RepositoryCallback;
import com.example.tasksyncprojectmanagementapp.data.repository.SyncRepository;
import com.example.tasksyncprojectmanagementapp.data.repository.TaskRepository;
import com.example.tasksyncprojectmanagementapp.domain.ProjectStatus;
import com.example.tasksyncprojectmanagementapp.sync.SyncScheduler;
import com.example.tasksyncprojectmanagementapp.sync.SyncState;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;

import java.util.List;

public class ProjectDetailsActivity extends AppCompatActivity
        implements ProjectTaskRecyclerAdapter.OnTaskInteractionListener {

    public static final String EXTRA_PROJECT_ID = "PROJECT_ID";

    private TextView tvProjectName;
    private TextView tvProjectStatus;
    private TextView tvProjectMembers;
    private TextView tvProjectProgress;
    private TextView tvEmptyTasks;
    private TextView tvSyncStatus;
    private ProgressBar projectProgressBar;
    private RecyclerView rvProjectTasks;

    private ProjectRepository projectRepository;
    private TaskRepository taskRepository;
    private AppExecutors.Cancellation activeOperation;
    private ProjectTaskRecyclerAdapter taskAdapter;
    private Project currentProject;
    private int projectId;
    private int userId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_project_details);

        projectRepository = new ProjectRepository(this);
        taskRepository = new TaskRepository(this);
        userId = new SessionManager(this).getUserId();
        projectId = getIntent().getIntExtra(EXTRA_PROJECT_ID, -1);

        if (userId == -1 || projectId == -1) {
            Toast.makeText(this, R.string.unable_to_open_project, Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        tvProjectName = findViewById(R.id.tvProjectName);
        tvProjectStatus = findViewById(R.id.tvProjectStatus);
        tvProjectMembers = findViewById(R.id.tvProjectMembers);
        tvProjectProgress = findViewById(R.id.tvProjectProgress);
        tvEmptyTasks = findViewById(R.id.tvEmptyTasks);
        tvSyncStatus = findViewById(R.id.tvSyncStatus);
        projectProgressBar = findViewById(R.id.projectProgressBar);
        rvProjectTasks = findViewById(R.id.rvProjectTasks);
        ImageButton btnBack = findViewById(R.id.btnBack);
        Button btnEditProject = findViewById(R.id.btnEditProject);
        Button btnDeleteProject = findViewById(R.id.btnDeleteProject);
        Button btnAddTask = findViewById(R.id.btnAddTask);

        taskAdapter = new ProjectTaskRecyclerAdapter(this);
        rvProjectTasks.setLayoutManager(new LinearLayoutManager(this));
        rvProjectTasks.setAdapter(taskAdapter);

        btnBack.setOnClickListener(v -> finish());
        btnEditProject.setOnClickListener(v -> showEditProjectSheet());
        btnDeleteProject.setOnClickListener(v -> showDeleteProjectConfirmation());
        btnAddTask.setOnClickListener(v -> {
            Intent intent = new Intent(this, AddTaskActivity.class);
            intent.putExtra(AddTaskActivity.EXTRA_PROJECT_ID, projectId);
            startActivity(intent);
        });

        getSupportFragmentManager().setFragmentResultListener(
                ProjectActionFragment.RESULT_KEY,
                this,
                (requestKey, result) -> {
                    if (result.getBoolean(ProjectActionFragment.RESULT_CHANGED, false)) {
                        loadProjectAndTasks();
                    }
                }
        );
        getSupportFragmentManager().setFragmentResultListener(
                TaskActionFragment.RESULT_KEY,
                this,
                (requestKey, result) -> {
                    if (result.getBoolean(TaskActionFragment.RESULT_CHANGED, false)) {
                        loadProjectAndTasks();
                    }
                }
        );
        observeSynchronization();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadProjectAndTasks();
    }

    private void loadProjectAndTasks() {
        cancelActiveOperation();
        activeOperation = projectRepository.getProjectAsync(
                projectId,
                userId,
                new RepositoryCallback<Project>() {
                    @Override
                    public void onSuccess(Project project) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (project == null || project.isDeleted()) {
                            Toast.makeText(
                                    ProjectDetailsActivity.this,
                                    R.string.project_no_longer_available,
                                    Toast.LENGTH_SHORT
                            ).show();
                            finish();
                            return;
                        }
                        currentProject = project;
                        renderProject(project);
                        loadTasks();
                    }

                    @Override
                    public void onError() {
                        showLoadFailure();
                    }
                }
        );
    }

    private void renderProject(Project project) {
        tvProjectName.setText(project.getTitle());
        tvProjectStatus.setText(StatusDisplay.projectLabel(this, project.getStatus()));
        applyProjectStatusStyle(project.getStatus());
        tvProjectMembers.setText(getResources().getQuantityString(
                R.plurals.project_members_count,
                project.getMembers(),
                project.getMembers()
        ));
        tvProjectProgress.setText(getString(
                R.string.progress_percent_formatted,
                project.getProgress()
        ));
        projectProgressBar.setProgress(project.getProgress());
    }

    private void applyProjectStatusStyle(String status) {
        int background;
        int foreground;
        if (ProjectStatus.matches(status, ProjectStatus.AT_RISK)) {
            background = R.drawable.bg_status_overdue;
            foreground = R.color.on_status_error;
        } else if (ProjectStatus.matches(status, ProjectStatus.COMPLETED)) {
            background = R.drawable.bg_status_completed;
            foreground = R.color.on_status_success;
        } else if (ProjectStatus.matches(status, ProjectStatus.ARCHIVED)) {
            background = R.drawable.bg_status_archived;
            foreground = R.color.on_status_archived;
        } else {
            background = R.drawable.bg_status_in_progress;
            foreground = R.color.on_status_in_progress;
        }
        tvProjectStatus.setBackgroundResource(background);
        tvProjectStatus.setTextColor(ContextCompat.getColor(this, foreground));
        projectProgressBar.setProgressDrawable(ContextCompat.getDrawable(
                this,
                ProjectStatus.matches(status, ProjectStatus.COMPLETED)
                        ? R.drawable.progress_completed_rounded
                        : R.drawable.progress_rounded
        ));
    }

    private void loadTasks() {
        cancelActiveOperation();
        activeOperation = taskRepository.getTasksAsync(
                userId,
                new RepositoryCallback<List<Task>>() {
                    @Override
                    public void onSuccess(List<Task> tasks) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        List<Task> projectTasks = new java.util.ArrayList<>();
                        if (tasks != null) {
                            for (Task task : tasks) {
                                if (task.getProjectId() == projectId) {
                                    projectTasks.add(task);
                                }
                            }
                        }
                        taskAdapter.submitList(projectTasks);
                        boolean isEmpty = projectTasks.isEmpty();
                        tvEmptyTasks.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
                        rvProjectTasks.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
                    }

                    @Override
                    public void onError() {
                        showLoadFailure();
                    }
                }
        );
    }

    private void showLoadFailure() {
        if (!isFinishing() && !isDestroyed()) {
            Toast.makeText(this, R.string.unable_to_load_project, Toast.LENGTH_LONG).show();
        }
    }

    private void showEditProjectSheet() {
        if (currentProject == null) {
            return;
        }
        String tag = "edit_project_details";
        if (getSupportFragmentManager().findFragmentByTag(tag) == null) {
            ProjectActionFragment.newEditInstance(currentProject.getId())
                    .show(getSupportFragmentManager(), tag);
        }
    }

    private void showDeleteProjectConfirmation() {
        if (currentProject == null) {
            return;
        }
        DialogVisuals.showDestructive(
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.delete_project)
                .setMessage(getString(
                        R.string.delete_project_named_confirmation,
                        currentProject.getTitle()
                ))
                .setPositiveButton(R.string.delete, (dialog, which) -> deleteProject())
                .setNegativeButton(R.string.cancel, null)
        );
    }

    private void deleteProject() {
        cancelActiveOperation();
        activeOperation = projectRepository.deleteAsync(
                projectId,
                userId,
                new RepositoryCallback<Boolean>() {
                    @Override
                    public void onSuccess(Boolean deleted) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (!Boolean.TRUE.equals(deleted)) {
                            showProjectDeleteFailure();
                            return;
                        }
                        SyncScheduler.requestImmediate(ProjectDetailsActivity.this);
                        TaskNotificationScheduler.requestImmediateCheck(
                                ProjectDetailsActivity.this
                        );
                        Toast.makeText(
                                ProjectDetailsActivity.this,
                                R.string.project_deleted,
                                Toast.LENGTH_SHORT
                        ).show();
                        finish();
                    }

                    @Override
                    public void onError() {
                        showProjectDeleteFailure();
                    }
                }
        );
    }

    private void showProjectDeleteFailure() {
        if (!isFinishing() && !isDestroyed()) {
            Toast.makeText(
                    this,
                    R.string.unable_to_delete_project,
                    Toast.LENGTH_LONG
            ).show();
        }
    }

    private void showDeleteTaskConfirmation(Task task) {
        DialogVisuals.showDestructive(
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.delete_task)
                .setMessage(getString(R.string.delete_task_named_confirmation, task.getTitle()))
                .setPositiveButton(
                        R.string.delete,
                        (dialog, which) -> deleteTask(task.getId())
                )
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
                            showTaskDeleteFailure();
                            return;
                        }
                        SyncScheduler.requestImmediate(ProjectDetailsActivity.this);
                        TaskNotificationScheduler.requestImmediateCheck(
                                ProjectDetailsActivity.this
                        );
                        Toast.makeText(
                                ProjectDetailsActivity.this,
                                R.string.task_deleted,
                                Toast.LENGTH_SHORT
                        ).show();
                        loadProjectAndTasks();
                    }

                    @Override
                    public void onError() {
                        showTaskDeleteFailure();
                    }
                }
        );
    }

    private void showTaskDeleteFailure() {
        if (!isFinishing() && !isDestroyed()) {
            Toast.makeText(this, R.string.unable_to_delete_task, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onTaskClick(Task task) {
        String tag = "edit_project_task";
        if (getSupportFragmentManager().findFragmentByTag(tag) == null) {
            TaskActionFragment.newEditInstance(task.getId())
                    .show(getSupportFragmentManager(), tag);
        }
    }

    @Override
    public void onTaskLongClick(Task task) {
        showDeleteTaskConfirmation(task);
    }

    private void observeSynchronization() {
        SyncRepository.getInstance(this).getState().observe(this, state -> {
            if (state.getPhase() == SyncState.Phase.SYNCING) {
                SyncStatusUi.showSyncing(tvSyncStatus);
            } else if (state.getPhase() == SyncState.Phase.FINISHED) {
                SyncStatusUi.showResult(tvSyncStatus, state.getResult());
                if (state.getResult().isSuccessful()
                        || state.getResult().getDownloadedRecords() > 0) {
                    loadProjectAndTasks();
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

    @Override
    protected void onDestroy() {
        cancelActiveOperation();
        if (projectRepository != null) {
            projectRepository.close();
            projectRepository = null;
        }
        if (taskRepository != null) {
            taskRepository.close();
            taskRepository = null;
        }
        super.onDestroy();
    }
}
