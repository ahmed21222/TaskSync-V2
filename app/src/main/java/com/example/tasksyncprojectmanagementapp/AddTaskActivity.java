package com.example.tasksyncprojectmanagementapp;

import android.app.DatePickerDialog;
import android.os.Bundle;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.Spinner;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.tasksyncprojectmanagementapp.data.repository.ProjectRepository;
import com.example.tasksyncprojectmanagementapp.data.repository.RepositoryCallback;
import com.example.tasksyncprojectmanagementapp.data.repository.TaskRepository;
import com.example.tasksyncprojectmanagementapp.domain.ValidationUtils;
import com.example.tasksyncprojectmanagementapp.sync.SyncScheduler;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;
import com.example.tasksyncprojectmanagementapp.util.SuccessAnimationOverlay;
import com.example.tasksyncprojectmanagementapp.util.TaskSyncAnimations;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

public class AddTaskActivity extends AppCompatActivity {

    public static final String EXTRA_PROJECT_ID = "PROJECT_ID";

    private EditText etTaskTitle, etDueDate, etAssignee, etSquad;
    private Spinner spPriority, spProjectTitle, spTaskStatus;
    private Button btnSaveTask;
    private ImageButton btnBack;
    private ProjectRepository projectRepository;
    private TaskRepository taskRepository;
    private AppExecutors.Cancellation pendingProjectLoad;
    private AppExecutors.Cancellation pendingSave;
    private int userId;
    private List<Project> availableProjects;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_add_task);

        projectRepository = new ProjectRepository(this);
        taskRepository = new TaskRepository(this);
        SessionManager session = new SessionManager(this);
        userId = session.getUserId();

        etTaskTitle = findViewById(R.id.etTaskTitle);
        spProjectTitle = findViewById(R.id.spProjectTitle);
        etDueDate = findViewById(R.id.etDueDate);
        etAssignee = findViewById(R.id.etAssignee);
        etSquad = findViewById(R.id.etSquad);
        spPriority = findViewById(R.id.spPriority);
        spTaskStatus = findViewById(R.id.spTaskStatus);
        btnSaveTask = findViewById(R.id.btnSaveTask);
        btnBack = findViewById(R.id.btnBack);
        TaskSyncAnimations.applyPressAnimation(btnSaveTask);

        if (!session.isLoggedIn() || userId == -1) {
            Toast.makeText(
                    this,
                    R.string.session_required,
                    Toast.LENGTH_SHORT
            ).show();
            finish();
            return;
        }

        setupProjectSpinner();

        btnBack.setOnClickListener(v -> finish());
        etDueDate.setOnClickListener(v -> showDatePicker());

        btnSaveTask.setOnClickListener(v -> {
            String title = etTaskTitle.getText().toString().trim();
            if (availableProjects == null || availableProjects.isEmpty()) {
                Toast.makeText(
                        this,
                        R.string.create_project_first,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }
            Project selectedProject = (Project) spProjectTitle.getSelectedItem();
            String date = etDueDate.getText().toString().trim();
            String priority = StatusDisplay.priorityValueAt(
                    spPriority.getSelectedItemPosition()
            );
            String status = StatusDisplay.taskValueAt(
                    spTaskStatus.getSelectedItemPosition()
            );
            String assignee = etAssignee.getText().toString().trim();
            String squad = etSquad.getText().toString().trim();

            if (title.isEmpty() || date.isEmpty()
                    || assignee.isEmpty() || squad.isEmpty()) {
                Toast.makeText(
                        this,
                        R.string.validation_fill_required_fields,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }
            if (!ValidationUtils.isIsoDate(date)) {
                Toast.makeText(
                        this,
                        R.string.validation_iso_date,
                        Toast.LENGTH_SHORT
                ).show();
                return;
            }

            if (userId != -1) {
                Task newTask = new Task(
                        title,
                        selectedProject.getId(),
                        selectedProject.getTitle(),
                        squad,
                        status,
                        date,
                        priority,
                        assignee
                );
                setSaving(true);
                pendingSave = taskRepository.createAsync(
                        newTask,
                        userId,
                        new RepositoryCallback<Boolean>() {
                            @Override
                            public void onSuccess(Boolean success) {
                                pendingSave = null;
                                if (Boolean.TRUE.equals(success)) {
                                    SyncScheduler.requestImmediate(
                                            AddTaskActivity.this
                                    );
                                    TaskNotificationScheduler
                                            .requestImmediateCheck(
                                                    AddTaskActivity.this
                                            );
                                    SuccessAnimationOverlay.show(
                                            AddTaskActivity.this,
                                            R.string.task_created,
                                            AddTaskActivity.this::finish
                                    );
                                } else {
                                    setSaving(false);
                                    Toast.makeText(
                                            AddTaskActivity.this,
                                            R.string.task_create_failed,
                                            Toast.LENGTH_SHORT
                                    ).show();
                                }
                            }

                            @Override
                            public void onError() {
                                pendingSave = null;
                                setSaving(false);
                                Toast.makeText(
                                        AddTaskActivity.this,
                                        R.string.local_storage_error,
                                        Toast.LENGTH_LONG
                                ).show();
                            }
                        }
                );
            } else {
                Toast.makeText(
                        this,
                        R.string.session_required,
                        Toast.LENGTH_SHORT
                ).show();
            }
        });
    }

    private void showDatePicker() {
        final Calendar c = Calendar.getInstance();
        int year = c.get(Calendar.YEAR);
        int month = c.get(Calendar.MONTH);
        int day = c.get(Calendar.DAY_OF_MONTH);

        DatePickerDialog datePickerDialog = new DatePickerDialog(this,
                (view, year1, monthOfYear, dayOfMonth) -> {
                    String selectedDate = String.format(Locale.US, "%d-%02d-%02d", year1, monthOfYear + 1, dayOfMonth);
                    etDueDate.setText(selectedDate);
                }, year, month, day);
        datePickerDialog.show();
    }

    private void setupProjectSpinner() {
        btnSaveTask.setEnabled(false);
        pendingProjectLoad = projectRepository.getProjectsAsync(
                userId,
                new RepositoryCallback<List<Project>>() {
                    @Override
                    public void onSuccess(List<Project> projects) {
                        pendingProjectLoad = null;
                        availableProjects = projects == null
                                ? new ArrayList<>()
                                : new ArrayList<>(projects);
                        showProjectChoices();
                    }

                    @Override
                    public void onError() {
                        pendingProjectLoad = null;
                        availableProjects = new ArrayList<>();
                        showProjectChoices();
                        Toast.makeText(
                                AddTaskActivity.this,
                                R.string.local_storage_error,
                                Toast.LENGTH_LONG
                        ).show();
                    }
                }
        );
    }

    private void showProjectChoices() {
        if (availableProjects.isEmpty()) {
            List<String> emptyMessage = new ArrayList<>();
            emptyMessage.add(getString(R.string.no_projects_available));
            ArrayAdapter<String> emptyAdapter = new ArrayAdapter<>(
                    this,
                    android.R.layout.simple_spinner_item,
                    emptyMessage
            );
            emptyAdapter.setDropDownViewResource(
                    android.R.layout.simple_spinner_dropdown_item
            );
            spProjectTitle.setAdapter(emptyAdapter);
            btnSaveTask.setEnabled(false);
            return;
        }

        ArrayAdapter<Project> adapter = new ArrayAdapter<>(
                this,
                android.R.layout.simple_spinner_item,
                availableProjects
        );
        adapter.setDropDownViewResource(
                android.R.layout.simple_spinner_dropdown_item
        );
        spProjectTitle.setAdapter(adapter);
        btnSaveTask.setEnabled(true);

        int requestedProjectId = getIntent().getIntExtra(
                EXTRA_PROJECT_ID,
                -1
        );
        if (requestedProjectId != -1) {
            for (int i = 0; i < availableProjects.size(); i++) {
                if (availableProjects.get(i).getId() == requestedProjectId) {
                    spProjectTitle.setSelection(i);
                    break;
                }
            }
        }
    }

    private void setSaving(boolean saving) {
        btnSaveTask.setEnabled(!saving
                && availableProjects != null
                && !availableProjects.isEmpty());
        btnSaveTask.setText(saving ? R.string.saving : R.string.add_task);
    }

    @Override
    protected void onDestroy() {
        if (pendingProjectLoad != null) {
            pendingProjectLoad.cancel();
        }
        if (pendingSave != null) {
            pendingSave.cancel();
        }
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
