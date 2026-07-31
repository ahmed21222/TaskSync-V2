package com.example.tasksyncprojectmanagementapp;

import android.app.DatePickerDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.example.tasksyncprojectmanagementapp.data.repository.ProjectRepository;
import com.example.tasksyncprojectmanagementapp.data.repository.RepositoryCallback;
import com.example.tasksyncprojectmanagementapp.data.repository.TaskRepository;
import com.example.tasksyncprojectmanagementapp.domain.ValidationUtils;
import com.example.tasksyncprojectmanagementapp.domain.TaskPriority;
import com.example.tasksyncprojectmanagementapp.domain.TaskStatus;
import com.example.tasksyncprojectmanagementapp.sync.SyncScheduler;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;
import com.example.tasksyncprojectmanagementapp.util.SuccessAnimationOverlay;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/**
 * Lifecycle-safe task editor.
 *
 * <p>The only edit argument is an owner-scoped local task ID. The current task is always loaded
 * again from the repository, so process recreation can never turn an edit operation into a create
 * operation or apply stale model data.</p>
 */
public final class TaskActionFragment extends BottomSheetDialogFragment {

    public static final String RESULT_KEY = "task_action_result";
    public static final String RESULT_CHANGED = "task_action_changed";

    private static final String ARG_TASK_ID = "task_id";
    private static final String STATE_TITLE = "form_title";
    private static final String STATE_DUE_DATE = "form_due_date";
    private static final String STATE_ASSIGNEE = "form_assignee";
    private static final String STATE_PROJECT_ID = "form_project_id";
    private static final String STATE_PRIORITY = "form_priority";
    private static final String STATE_STATUS = "form_status";
    private static final String STATE_FORM_READY = "form_ready";

    private EditText etTaskTitle;
    private EditText etDueDate;
    private EditText etAssignee;
    private Spinner spPriority;
    private Spinner spProjectTitle;
    private Spinner spTaskStatus;
    private TextView tvFragmentTitle;
    private Button btnAction;
    private Button btnMarkCompleted;
    private ImageButton btnDelete;

    private TaskRepository taskRepository;
    private ProjectRepository projectRepository;
    private AppExecutors.Cancellation activeOperation;
    private List<Project> availableProjects = new ArrayList<>();
    private Task loadedTask;
    private Bundle restoredForm;
    private int userId = -1;
    private boolean editMode;
    private boolean formReady;
    private boolean operationInProgress;

    public static TaskActionFragment newCreateInstance() {
        return new TaskActionFragment();
    }

    public static TaskActionFragment newEditInstance(int taskId) {
        TaskActionFragment fragment = new TaskActionFragment();
        Bundle arguments = new Bundle();
        arguments.putInt(ARG_TASK_ID, taskId);
        fragment.setArguments(arguments);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(
            @NonNull LayoutInflater inflater,
            @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState
    ) {
        return inflater.inflate(R.layout.fragment_task_action, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        editMode = getArguments() != null && getArguments().containsKey(ARG_TASK_ID);
        restoredForm = savedInstanceState != null
                && savedInstanceState.getBoolean(STATE_FORM_READY, false)
                ? new Bundle(savedInstanceState)
                : null;
        userId = new SessionManager(requireContext()).getUserId();
        taskRepository = new TaskRepository(requireContext());
        projectRepository = new ProjectRepository(requireContext());

        bindViews(view);
        configureMode();
        restoreSimpleFormValues();

        etDueDate.setOnClickListener(ignored -> showDatePicker());
        btnAction.setOnClickListener(ignored -> submit());
        btnDelete.setOnClickListener(ignored -> showDeleteConfirmation());
        btnMarkCompleted.setOnClickListener(ignored -> markTaskCompleted());

        if (userId == -1) {
            showUnavailableAndDismiss(R.string.session_required);
            return;
        }
        if (editMode && taskId() <= 0) {
            showUnavailableAndDismiss(R.string.task_no_longer_available);
            return;
        }
        loadProjects();
    }

    private void bindViews(View view) {
        tvFragmentTitle = view.findViewById(R.id.tvFragmentTitle);
        etTaskTitle = view.findViewById(R.id.etTaskTitle);
        spProjectTitle = view.findViewById(R.id.spProjectTitle);
        etDueDate = view.findViewById(R.id.etDueDate);
        etAssignee = view.findViewById(R.id.etAssignee);
        spPriority = view.findViewById(R.id.spPriority);
        spTaskStatus = view.findViewById(R.id.spTaskStatus);
        btnAction = view.findViewById(R.id.btnAction);
        btnMarkCompleted = view.findViewById(R.id.btnMarkCompleted);
        btnDelete = view.findViewById(R.id.btnDeleteTask);
    }

    private ArrayAdapter<String> labelAdapter(String... labels) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                requireContext(),
                android.R.layout.simple_spinner_item,
                labels
        );
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    private void configureMode() {
        if (editMode) {
            tvFragmentTitle.setText(R.string.edit_task_details);
            tvFragmentTitle.setTextColor(
                    ContextCompat.getColor(requireContext(), R.color.primary)
            );
            btnAction.setText(R.string.save_changes);
            btnAction.setBackgroundTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(requireContext(), R.color.secondary_dark)
            ));
            btnDelete.setVisibility(View.VISIBLE);
        } else {
            tvFragmentTitle.setText(R.string.add_new_task);
            btnAction.setText(R.string.create_task);
        }
        setLoading(true);
    }

    private void restoreSimpleFormValues() {
        if (restoredForm == null) {
            return;
        }
        etTaskTitle.setText(restoredForm.getString(STATE_TITLE, ""));
        etDueDate.setText(restoredForm.getString(STATE_DUE_DATE, ""));
        etAssignee.setText(restoredForm.getString(STATE_ASSIGNEE, ""));
        spPriority.setSelection(StatusDisplay.priorityPosition(
                restoredForm.getString(STATE_PRIORITY, TaskPriority.MEDIUM)
        ));
        spTaskStatus.setSelection(StatusDisplay.taskPosition(
                restoredForm.getString(STATE_STATUS, TaskStatus.PENDING)
        ));
    }

    private void loadProjects() {
        cancelActiveOperation();
        activeOperation = projectRepository.getProjectsAsync(
                userId,
                new RepositoryCallback<List<Project>>() {
                    @Override
                    public void onSuccess(List<Project> projects) {
                        if (!hasUsableView()) {
                            return;
                        }
                        availableProjects = projects == null
                                ? new ArrayList<>()
                                : new ArrayList<>(projects);
                        bindProjects();
                        if (editMode) {
                            loadTask();
                        } else {
                            finishCreateLoad();
                        }
                    }

                    @Override
                    public void onError() {
                        showLoadFailure();
                    }
                }
        );
    }

    private void bindProjects() {
        if (availableProjects.isEmpty()) {
            ArrayAdapter<String> adapter = labelAdapter(
                    getString(R.string.no_projects_available)
            );
            spProjectTitle.setAdapter(adapter);
            return;
        }
        ArrayAdapter<Project> adapter = new ArrayAdapter<>(
                requireContext(),
                android.R.layout.simple_spinner_item,
                availableProjects
        );
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spProjectTitle.setAdapter(adapter);
    }

    private void finishCreateLoad() {
        formReady = true;
        if (availableProjects.isEmpty()) {
            setLoading(false);
            btnAction.setEnabled(false);
            Toast.makeText(
                    requireContext(),
                    R.string.create_project_first,
                    Toast.LENGTH_LONG
            ).show();
            return;
        }
        if (restoredForm != null) {
            selectProject(restoredForm.getInt(STATE_PROJECT_ID, -1));
        }
        setLoading(false);
    }

    private void loadTask() {
        cancelActiveOperation();
        activeOperation = taskRepository.getTaskAsync(
                taskId(),
                userId,
                new RepositoryCallback<Task>() {
                    @Override
                    public void onSuccess(Task task) {
                        if (!hasUsableView()) {
                            return;
                        }
                        if (task == null || task.isDeleted()) {
                            showUnavailableAndDismiss(R.string.task_no_longer_available);
                            return;
                        }
                        loadedTask = task;
                        int projectId = restoredForm == null
                                ? task.getProjectId()
                                : restoredForm.getInt(STATE_PROJECT_ID, task.getProjectId());
                        if (!selectProject(projectId)) {
                            boolean recoverableOrphan = task.getProjectId() <= 0
                                    || task.getProjectStableId() == null
                                    || task.getProjectStableId().trim().isEmpty();
                            if (!recoverableOrphan) {
                                showUnavailableAndDismiss(
                                        R.string.task_project_no_longer_available
                                );
                                return;
                            }
                            if (availableProjects.isEmpty()) {
                                if (restoredForm == null) {
                                    populateTask(task);
                                }
                                formReady = true;
                                setLoading(false);
                                btnAction.setEnabled(false);
                                Toast.makeText(
                                        requireContext(),
                                        R.string.task_project_reassignment_create_project,
                                        Toast.LENGTH_LONG
                                ).show();
                                return;
                            }
                            spProjectTitle.setSelection(0);
                            Toast.makeText(
                                    requireContext(),
                                    R.string.task_project_reassignment_required,
                                    Toast.LENGTH_LONG
                            ).show();
                        }
                        if (restoredForm == null) {
                            populateTask(task);
                        }
                        btnMarkCompleted.setVisibility(
                                TaskStatus.isCompleted(task.getStatus())
                                        ? View.GONE
                                        : View.VISIBLE
                        );
                        formReady = true;
                        setLoading(false);
                    }

                    @Override
                    public void onError() {
                        showLoadFailure();
                    }
                }
        );
    }

    private void populateTask(Task task) {
        etTaskTitle.setText(task.getTitle());
        etDueDate.setText(task.getDueDate());
        etAssignee.setText(task.getAssignee());
        spPriority.setSelection(StatusDisplay.priorityPosition(task.getPriority()));
        spTaskStatus.setSelection(StatusDisplay.taskPosition(task.getStatus()));
    }

    private boolean selectProject(int projectId) {
        for (int index = 0; index < availableProjects.size(); index++) {
            if (availableProjects.get(index).getId() == projectId) {
                spProjectTitle.setSelection(index);
                return true;
            }
        }
        return false;
    }

    private void submit() {
        if (operationInProgress) {
            return;
        }
        if (editMode && loadedTask == null) {
            showUnavailableAndDismiss(R.string.task_no_longer_available);
            return;
        }
        if (availableProjects.isEmpty()
                || !(spProjectTitle.getSelectedItem() instanceof Project)) {
            Toast.makeText(requireContext(), R.string.create_project_first, Toast.LENGTH_SHORT)
                    .show();
            return;
        }

        String title = text(etTaskTitle);
        String dueDate = text(etDueDate);
        String assignee = text(etAssignee);
        if (title.isEmpty() || dueDate.isEmpty() || assignee.isEmpty()) {
            Toast.makeText(
                    requireContext(),
                    R.string.validation_fill_required_fields,
                    Toast.LENGTH_SHORT
            )
                    .show();
            return;
        }
        if (!ValidationUtils.isIsoDate(dueDate)) {
            Toast.makeText(requireContext(), R.string.validation_iso_date, Toast.LENGTH_SHORT)
                    .show();
            return;
        }

        Project project = (Project) spProjectTitle.getSelectedItem();
        String priority = StatusDisplay.priorityValueAt(spPriority.getSelectedItemPosition());
        String status = StatusDisplay.taskValueAt(spTaskStatus.getSelectedItemPosition());

        if (editMode) {
            loadedTask.setTitle(title);
            loadedTask.setProjectId(project.getId());
            loadedTask.setProjectStableId(project.getStableId());
            loadedTask.setProjectTitle(project.getTitle());
            loadedTask.setDueDate(dueDate);
            loadedTask.setPriority(priority);
            loadedTask.setStatus(status);
            loadedTask.setAssignee(assignee);
            runTaskUpdate(loadedTask, R.string.task_updated);
            return;
        }

        Task task = new Task(
                title,
                project.getId(),
                project.getTitle(),
                getString(R.string.squad),
                status,
                dueDate,
                priority,
                assignee
        );
        task.setProjectStableId(project.getStableId());
        runTaskCreate(task);
    }

    private void runTaskCreate(Task task) {
        setWriting();
        cancelActiveOperation();
        activeOperation = taskRepository.createAsync(
                task,
                userId,
                mutationCallback(R.string.task_created)
        );
    }

    private void runTaskUpdate(Task task, int successMessage) {
        setWriting();
        cancelActiveOperation();
        activeOperation = taskRepository.updateAsync(
                task,
                mutationCallback(successMessage)
        );
    }

    private RepositoryCallback<Boolean> mutationCallback(int successMessage) {
        return new RepositoryCallback<Boolean>() {
            @Override
            public void onSuccess(Boolean changed) {
                if (!hasUsableView()) {
                    return;
                }
                if (!Boolean.TRUE.equals(changed)) {
                    showMutationFailure();
                    return;
                }
                onMutationSucceeded(successMessage);
            }

            @Override
            public void onError() {
                showMutationFailure();
            }
        };
    }

    private void markTaskCompleted() {
        if (operationInProgress || loadedTask == null) {
            return;
        }
        loadedTask.setStatus(TaskStatus.COMPLETED);
        runTaskUpdate(loadedTask, R.string.task_completed);
    }

    private void showDeleteConfirmation() {
        if (operationInProgress || loadedTask == null) {
            return;
        }
        DialogVisuals.showDestructive(
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.delete_task)
                .setMessage(R.string.delete_task_confirmation)
                .setPositiveButton(R.string.delete, (dialog, which) -> deleteTask())
                .setNegativeButton(R.string.cancel, null)
        );
    }

    private void deleteTask() {
        setWriting();
        cancelActiveOperation();
        activeOperation = taskRepository.deleteAsync(
                taskId(),
                userId,
                mutationCallback(R.string.task_deleted)
        );
    }

    private void onMutationSucceeded(int successMessage) {
        Context appContext = requireContext().getApplicationContext();
        SyncScheduler.requestImmediate(appContext);
        TaskNotificationScheduler.requestImmediateCheck(appContext);
        Bundle result = new Bundle();
        result.putBoolean(RESULT_CHANGED, true);
        getParentFragmentManager().setFragmentResult(RESULT_KEY, result);
        if (successMessage == R.string.task_created
                || successMessage == R.string.task_completed) {
            android.app.Activity hostActivity = requireActivity();
            dismissAllowingStateLoss();
            SuccessAnimationOverlay.show(hostActivity, successMessage, () -> {
            });
            return;
        }
        Toast.makeText(requireContext(), successMessage, Toast.LENGTH_SHORT).show();
        dismissAllowingStateLoss();
    }

    private void setWriting() {
        operationInProgress = true;
        setFormEnabled(false);
        btnAction.setEnabled(false);
        btnDelete.setEnabled(false);
        btnMarkCompleted.setEnabled(false);
        btnAction.setText(R.string.saving);
    }

    private void setLoading(boolean loading) {
        operationInProgress = loading;
        setFormEnabled(!loading);
        btnAction.setEnabled(!loading);
        btnDelete.setEnabled(!loading);
        btnMarkCompleted.setEnabled(!loading);
        if (loading) {
            btnAction.setText(R.string.loading);
        } else {
            btnAction.setText(editMode ? R.string.save_changes : R.string.create_task);
        }
    }

    private void setFormEnabled(boolean enabled) {
        etTaskTitle.setEnabled(enabled);
        etDueDate.setEnabled(enabled);
        etAssignee.setEnabled(enabled);
        spPriority.setEnabled(enabled);
        spProjectTitle.setEnabled(enabled);
        spTaskStatus.setEnabled(enabled);
    }

    private void showMutationFailure() {
        if (!hasUsableView()) {
            return;
        }
        setLoading(false);
        Toast.makeText(requireContext(), R.string.unable_to_save_changes, Toast.LENGTH_LONG)
                .show();
    }

    private void showLoadFailure() {
        if (!hasUsableView()) {
            return;
        }
        setLoading(false);
        btnAction.setEnabled(false);
        Toast.makeText(requireContext(), R.string.unable_to_load_task, Toast.LENGTH_LONG).show();
    }

    private void showUnavailableAndDismiss(int message) {
        if (!isAdded()) {
            return;
        }
        Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
        dismissAllowingStateLoss();
    }

    private boolean hasUsableView() {
        return isAdded() && getView() != null;
    }

    private int taskId() {
        Bundle arguments = getArguments();
        return arguments == null ? -1 : arguments.getInt(ARG_TASK_ID, -1);
    }

    private static String text(EditText view) {
        return view.getText().toString().trim();
    }

    private void showDatePicker() {
        Calendar selected = Calendar.getInstance();
        String currentDate = text(etDueDate);
        if (ValidationUtils.isIsoDate(currentDate)) {
            String[] pieces = currentDate.split("-");
            selected.set(
                    Integer.parseInt(pieces[0]),
                    Integer.parseInt(pieces[1]) - 1,
                    Integer.parseInt(pieces[2])
            );
        }
        DatePickerDialog dialog = new DatePickerDialog(
                requireContext(),
                (picker, year, month, day) -> etDueDate.setText(String.format(
                        Locale.US,
                        "%d-%02d-%02d",
                        year,
                        month + 1,
                        day
                )),
                selected.get(Calendar.YEAR),
                selected.get(Calendar.MONTH),
                selected.get(Calendar.DAY_OF_MONTH)
        );
        dialog.show();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (etTaskTitle == null) {
            return;
        }
        outState.putBoolean(STATE_FORM_READY, formReady);
        outState.putString(STATE_TITLE, text(etTaskTitle));
        outState.putString(STATE_DUE_DATE, text(etDueDate));
        outState.putString(STATE_ASSIGNEE, text(etAssignee));
        int projectPosition = spProjectTitle.getSelectedItemPosition();
        if (projectPosition >= 0 && projectPosition < availableProjects.size()) {
            outState.putInt(
                    STATE_PROJECT_ID,
                    availableProjects.get(projectPosition).getId()
            );
        }
        int priorityPosition = spPriority.getSelectedItemPosition();
        if (priorityPosition >= 0) {
            outState.putString(
                    STATE_PRIORITY,
                    StatusDisplay.priorityValueAt(priorityPosition)
            );
        }
        int statusPosition = spTaskStatus.getSelectedItemPosition();
        if (statusPosition >= 0) {
            outState.putString(
                    STATE_STATUS,
                    StatusDisplay.taskValueAt(statusPosition)
            );
        }
    }

    private void cancelActiveOperation() {
        if (activeOperation != null) {
            activeOperation.cancel();
            activeOperation = null;
        }
    }

    @Override
    public void onDestroyView() {
        cancelActiveOperation();
        if (taskRepository != null) {
            taskRepository.close();
            taskRepository = null;
        }
        if (projectRepository != null) {
            projectRepository.close();
            projectRepository = null;
        }
        etTaskTitle = null;
        etDueDate = null;
        etAssignee = null;
        spPriority = null;
        spProjectTitle = null;
        spTaskStatus = null;
        tvFragmentTitle = null;
        btnAction = null;
        btnMarkCompleted = null;
        btnDelete = null;
        loadedTask = null;
        availableProjects = new ArrayList<>();
        restoredForm = null;
        super.onDestroyView();
    }
}
