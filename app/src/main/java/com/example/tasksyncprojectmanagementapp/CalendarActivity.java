package com.example.tasksyncprojectmanagementapp;

import android.content.Intent;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.tasksyncprojectmanagementapp.data.repository.RepositoryCallback;
import com.example.tasksyncprojectmanagementapp.data.repository.SyncRepository;
import com.example.tasksyncprojectmanagementapp.data.repository.TaskRepository;
import com.example.tasksyncprojectmanagementapp.domain.TaskPriority;
import com.example.tasksyncprojectmanagementapp.domain.TaskStatus;
import com.example.tasksyncprojectmanagementapp.sync.SyncScheduler;
import com.example.tasksyncprojectmanagementapp.sync.SyncState;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;
import com.google.android.material.button.MaterialButton;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class CalendarActivity extends AppCompatActivity
        implements ProjectTaskRecyclerAdapter.OnTaskInteractionListener {

    private enum TaskFilter {
        UPCOMING,
        TODAY,
        OVERDUE,
        SELECTED_DAY
    }

    private RecyclerView rvCalendarDays;
    private RecyclerView rvCalendarTasks;
    private TextView tvCurrentMonth;
    private TextView tvUpcomingTitle;
    private TextView tvEmptyTasks;
    private TextView tvSyncStatus;
    private MaterialButton btnUpcoming;
    private MaterialButton btnToday;
    private MaterialButton btnOverdue;
    private MaterialButton btnSelectedDay;

    private TaskRepository taskRepository;
    private AppExecutors.Cancellation activeOperation;
    private CalendarDayAdapter calendarDayAdapter;
    private ProjectTaskRecyclerAdapter taskAdapter;
    private List<Task> allUserTasks = new ArrayList<>();
    private final Map<String, List<Task>> tasksByDate = new HashMap<>();

    private Calendar displayedMonth;
    private String selectedDate;
    private TaskFilter currentFilter = TaskFilter.UPCOMING;
    private int userId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_calendar);

        taskRepository = new TaskRepository(this);
        userId = new SessionManager(this).getUserId();

        if (userId == -1) {
            finish();
            return;
        }

        bindViews();
        setupCalendar();
        setupFilters();
        setupTaskList();
        setupNavigation();
        getSupportFragmentManager().setFragmentResultListener(
                TaskActionFragment.RESULT_KEY,
                this,
                (requestKey, result) -> {
                    if (result.getBoolean(TaskActionFragment.RESULT_CHANGED, false)) {
                        refreshTasks();
                    }
                }
        );
        observeSynchronization();

        Calendar today = Calendar.getInstance();
        displayedMonth = (Calendar) today.clone();
        displayedMonth.set(Calendar.DAY_OF_MONTH, 1);
        selectedDate = toDateKey(today);

        refreshTasks();
        renderCalendar();
        applyFilter(TaskFilter.UPCOMING);
    }

    private void bindViews() {
        rvCalendarDays = findViewById(R.id.rvCalendarDays);
        rvCalendarTasks = findViewById(R.id.rvCalendarTasks);
        tvCurrentMonth = findViewById(R.id.tvCurrentMonth);
        tvUpcomingTitle = findViewById(R.id.tvUpcomingTitle);
        tvEmptyTasks = findViewById(R.id.tvEmptyTasks);
        tvSyncStatus = findViewById(R.id.tvSyncStatus);
        btnUpcoming = findViewById(R.id.btnUpcoming);
        btnToday = findViewById(R.id.btnToday);
        btnOverdue = findViewById(R.id.btnOverdue);
        btnSelectedDay = findViewById(R.id.btnSelectedDay);
    }

    private void setupCalendar() {
        calendarDayAdapter = new CalendarDayAdapter(day -> {
            selectedDate = day.getDateKey();
            renderCalendar();
            applyFilter(TaskFilter.SELECTED_DAY);
        });
        rvCalendarDays.setLayoutManager(new GridLayoutManager(this, 7));
        rvCalendarDays.setAdapter(calendarDayAdapter);

        ImageButton btnPreviousMonth = findViewById(R.id.btnPreviousMonth);
        ImageButton btnNextMonth = findViewById(R.id.btnNextMonth);

        btnPreviousMonth.setOnClickListener(v -> {
            displayedMonth.add(Calendar.MONTH, -1);
            renderCalendar();
        });
        btnNextMonth.setOnClickListener(v -> {
            displayedMonth.add(Calendar.MONTH, 1);
            renderCalendar();
        });
    }

    private void setupFilters() {
        btnUpcoming.setOnClickListener(v -> applyFilter(TaskFilter.UPCOMING));
        btnToday.setOnClickListener(v -> {
            Calendar today = Calendar.getInstance();
            selectedDate = toDateKey(today);
            displayedMonth = (Calendar) today.clone();
            displayedMonth.set(Calendar.DAY_OF_MONTH, 1);
            renderCalendar();
            applyFilter(TaskFilter.TODAY);
        });
        btnOverdue.setOnClickListener(v -> applyFilter(TaskFilter.OVERDUE));
        btnSelectedDay.setOnClickListener(v -> applyFilter(TaskFilter.SELECTED_DAY));
    }

    private void setupTaskList() {
        taskAdapter = new ProjectTaskRecyclerAdapter(this);
        rvCalendarTasks.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(this));
        rvCalendarTasks.setAdapter(taskAdapter);
        rvCalendarTasks.setNestedScrollingEnabled(false);
    }

    private void refreshTasks() {
        cancelActiveOperation();
        activeOperation = taskRepository.getTasksAsync(
                userId,
                new RepositoryCallback<List<Task>>() {
                    @Override
                    public void onSuccess(List<Task> tasks) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        rebuildTaskIndex(tasks);
                        if (displayedMonth != null) {
                            renderCalendar();
                            applyFilter(currentFilter);
                        }
                    }

                    @Override
                    public void onError() {
                        if (!isFinishing() && !isDestroyed()) {
                            android.widget.Toast.makeText(
                                    CalendarActivity.this,
                                    R.string.unable_to_load_tasks,
                                    android.widget.Toast.LENGTH_LONG
                            ).show();
                        }
                    }
                }
        );
    }

    private void rebuildTaskIndex(List<Task> tasks) {
        allUserTasks = tasks == null ? new ArrayList<>() : tasks;
        tasksByDate.clear();

        for (Task task : allUserTasks) {
            String dateKey = normalizeDate(task.getDueDate());
            if (dateKey.isEmpty()) {
                continue;
            }
            tasksByDate.computeIfAbsent(dateKey, key -> new ArrayList<>()).add(task);
        }
    }

    private void renderCalendar() {
        SimpleDateFormat monthFormat = new SimpleDateFormat("MMMM yyyy", Locale.getDefault());
        tvCurrentMonth.setText(monthFormat.format(displayedMonth.getTime()));

        Calendar firstDay = (Calendar) displayedMonth.clone();
        firstDay.set(Calendar.DAY_OF_MONTH, 1);
        int leadingEmptyDays = firstDay.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY;
        int daysInMonth = firstDay.getActualMaximum(Calendar.DAY_OF_MONTH);
        String todayKey = toDateKey(Calendar.getInstance());

        List<CalendarDay> calendarDays = new ArrayList<>();
        for (int i = 0; i < leadingEmptyDays; i++) {
            calendarDays.add(CalendarDay.empty());
        }

        for (int dayNumber = 1; dayNumber <= daysInMonth; dayNumber++) {
            Calendar date = (Calendar) firstDay.clone();
            date.set(Calendar.DAY_OF_MONTH, dayNumber);
            String dateKey = toDateKey(date);
            List<Task> tasks = tasksByDate.getOrDefault(dateKey, Collections.emptyList());

            boolean hasOverdueTask = false;
            boolean hasHighPriorityTask = false;
            for (Task task : tasks) {
                if (!isCompleted(task) && dateKey.compareTo(todayKey) < 0) {
                    hasOverdueTask = true;
                }
                if (!isCompleted(task)
                        && TaskPriority.matches(task.getPriority(), TaskPriority.HIGH)) {
                    hasHighPriorityTask = true;
                }
            }

            calendarDays.add(new CalendarDay(
                    dayNumber,
                    dateKey,
                    tasks.size(),
                    dateKey.equals(todayKey),
                    hasOverdueTask,
                    hasHighPriorityTask
            ));
        }

        while (calendarDays.size() < 42) {
            calendarDays.add(CalendarDay.empty());
        }

        calendarDayAdapter.submitDays(calendarDays, selectedDate);
        updateSelectedDayButton();
    }

    private void applyFilter(TaskFilter filter) {
        currentFilter = filter;
        String todayKey = toDateKey(Calendar.getInstance());
        List<Task> filteredTasks = new ArrayList<>();

        for (Task task : allUserTasks) {
            String taskDate = normalizeDate(task.getDueDate());
            switch (filter) {
                case UPCOMING:
                    if (!isCompleted(task) && taskDate.compareTo(todayKey) >= 0) {
                        filteredTasks.add(task);
                    }
                    break;
                case TODAY:
                    if (taskDate.equals(todayKey)) {
                        filteredTasks.add(task);
                    }
                    break;
                case OVERDUE:
                    if (!isCompleted(task) && !taskDate.isEmpty()
                            && taskDate.compareTo(todayKey) < 0) {
                        filteredTasks.add(task);
                    }
                    break;
                case SELECTED_DAY:
                    if (taskDate.equals(selectedDate)) {
                        filteredTasks.add(task);
                    }
                    break;
            }
        }

        filteredTasks.sort(Comparator
                .comparing((Task task) -> normalizeDate(task.getDueDate()))
                .thenComparingInt(this::priorityRank));

        updateTaskHeader(filter, filteredTasks.size());
        updateFilterButtons(filter);
        tvEmptyTasks.setText(emptyMessage(filter));
        taskAdapter.submitList(filteredTasks);
        boolean isEmpty = filteredTasks.isEmpty();
        tvEmptyTasks.setVisibility(isEmpty ? android.view.View.VISIBLE : android.view.View.GONE);
        rvCalendarTasks.setVisibility(isEmpty ? android.view.View.GONE : android.view.View.VISIBLE);
    }

    private void updateTaskHeader(TaskFilter filter, int count) {
        String title;
        switch (filter) {
            case TODAY:
                title = getString(R.string.calendar_tasks_today);
                break;
            case OVERDUE:
                title = getString(R.string.calendar_tasks_overdue);
                break;
            case SELECTED_DAY:
                title = getString(
                        R.string.calendar_tasks_on_date,
                        selectedDateLabel()
                );
                break;
            case UPCOMING:
            default:
                title = getString(R.string.upcoming_tasks);
                break;
        }
        tvUpcomingTitle.setText(getString(
                R.string.calendar_task_header_count,
                title,
                count
        ));
    }

    private String emptyMessage(TaskFilter filter) {
        switch (filter) {
            case TODAY:
                return getString(R.string.calendar_no_tasks_today);
            case OVERDUE:
                return getString(R.string.calendar_no_overdue_tasks);
            case SELECTED_DAY:
                return getString(
                        R.string.calendar_no_tasks_on_date,
                        selectedDateLabel()
                );
            case UPCOMING:
            default:
                return getString(R.string.calendar_no_upcoming_tasks);
        }
    }

    private void updateFilterButtons(TaskFilter selectedFilter) {
        styleFilterButton(btnUpcoming, selectedFilter == TaskFilter.UPCOMING);
        styleFilterButton(btnToday, selectedFilter == TaskFilter.TODAY);
        styleFilterButton(btnOverdue, selectedFilter == TaskFilter.OVERDUE);
        styleFilterButton(btnSelectedDay, selectedFilter == TaskFilter.SELECTED_DAY);
    }

    private void styleFilterButton(MaterialButton button, boolean selected) {
        int backgroundColor = selected
                ? R.color.brand_primary
                : R.color.surface_secondary;
        int textColor = selected
                ? R.color.on_brand_primary
                : R.color.interactive_emphasis;
        button.setBackgroundTintList(ColorStateList.valueOf(
                ContextCompat.getColor(this, backgroundColor)));
        button.setTextColor(ContextCompat.getColor(this, textColor));
    }

    private void updateSelectedDayButton() {
        btnSelectedDay.setText(getString(
                R.string.calendar_selected_date,
                selectedDateLabel()
        ));
    }

    private String selectedDateLabel() {
        try {
            Date date = dateFormat().parse(selectedDate);
            if (date == null) {
                return selectedDate;
            }
            return new SimpleDateFormat("MMM d", Locale.getDefault()).format(date);
        } catch (ParseException exception) {
            return selectedDate;
        }
    }

    private int priorityRank(Task task) {
        if (TaskPriority.matches(task.getPriority(), TaskPriority.HIGH)) {
            return 0;
        }
        if (TaskPriority.matches(task.getPriority(), TaskPriority.MEDIUM)) {
            return 1;
        }
        return 2;
    }

    private boolean isCompleted(Task task) {
        return TaskStatus.isCompleted(task.getStatus());
    }

    private String normalizeDate(String value) {
        if (value == null || value.trim().isEmpty()) {
            return "";
        }
        try {
            Date parsedDate = dateFormat().parse(value.trim());
            return parsedDate == null ? "" : dateFormat().format(parsedDate);
        } catch (ParseException exception) {
            return "";
        }
    }

    private String toDateKey(Calendar calendar) {
        return dateFormat().format(calendar.getTime());
    }

    private SimpleDateFormat dateFormat() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        format.setLenient(false);
        return format;
    }

    private void setupNavigation() {
        findViewById(R.id.btnProfile).setOnClickListener(v ->
                startActivity(new Intent(this, ProfileActivity.class)));

        findViewById(R.id.navDashboard).setOnClickListener(v -> {
            Intent intent = new Intent(this, ProjectListActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
            finish();
        });

        findViewById(R.id.navTasks).setOnClickListener(v -> {
            startActivity(new Intent(this, TaskManagementActivity.class));
            finish();
        });
    }

    @Override
    public void onTaskClick(Task task) {
        String tag = "calendar_edit_task";
        if (getSupportFragmentManager().findFragmentByTag(tag) == null) {
            TaskActionFragment.newEditInstance(task.getId())
                    .show(getSupportFragmentManager(), tag);
        }
    }

    @Override
    public void onTaskLongClick(Task task) {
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
                            showDeleteFailure();
                            return;
                        }
                        SyncScheduler.requestImmediate(CalendarActivity.this);
                        TaskNotificationScheduler.requestImmediateCheck(
                                CalendarActivity.this
                        );
                        refreshTasks();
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
            android.widget.Toast.makeText(
                    this,
                    R.string.unable_to_delete_task,
                    android.widget.Toast.LENGTH_LONG
            ).show();
        }
    }

    private void observeSynchronization() {
        SyncRepository.getInstance(this).getState().observe(this, state -> {
            if (state.getPhase() == SyncState.Phase.SYNCING) {
                SyncStatusUi.showSyncing(tvSyncStatus);
            } else if (state.getPhase() == SyncState.Phase.FINISHED) {
                SyncStatusUi.showResult(tvSyncStatus, state.getResult());
                if (state.getResult().isSuccessful()
                        || state.getResult().getDownloadedRecords() > 0) {
                    refreshTasks();
                }
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (taskRepository != null && userId != -1) {
            refreshTasks();
        }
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
        if (taskRepository != null) {
            taskRepository.close();
            taskRepository = null;
        }
        super.onDestroy();
    }
}
