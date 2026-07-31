package com.example.tasksyncprojectmanagementapp.data.repository;

import android.content.Context;

import com.example.tasksyncprojectmanagementapp.Task;
import com.example.tasksyncprojectmanagementapp.data.local.AppDatabaseHelper;
import com.example.tasksyncprojectmanagementapp.data.local.ProjectDao;
import com.example.tasksyncprojectmanagementapp.data.local.SyncMetadataDao;
import com.example.tasksyncprojectmanagementapp.data.local.TaskDao;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;

import java.util.List;

public final class TaskRepository extends LocalRepositorySupport implements AutoCloseable {

    private final AppDatabaseHelper database;
    private final TaskDao taskDao;

    public TaskRepository(Context context) {
        database = new AppDatabaseHelper(context.getApplicationContext());
        SyncMetadataDao syncMetadataDao = new SyncMetadataDao(database);
        ProjectDao projectDao = new ProjectDao(database, syncMetadataDao);
        taskDao = new TaskDao(database, projectDao, syncMetadataDao);
    }

    public List<Task> getTasks(int userId) {
        return taskDao.getUserTasks(userId);
    }

    public List<Task> getTasksForProject(int projectId, int userId) {
        return taskDao.getTasksByProjectId(projectId, userId);
    }

    public Task getTask(int taskId, int userId) {
        return taskDao.getTaskById(taskId, userId);
    }

    public boolean create(Task task, int userId) {
        return taskDao.addTask(task, userId);
    }

    public boolean update(Task task) {
        return taskDao.updateTask(task);
    }

    public boolean delete(int taskId, int userId) {
        return taskDao.deleteTask(taskId, userId);
    }

    public AppExecutors.Cancellation getTasksAsync(
            int userId,
            RepositoryCallback<List<Task>> callback
    ) {
        return runAsync(() -> getTasks(userId), callback);
    }

    public AppExecutors.Cancellation getTaskAsync(
            int taskId,
            int userId,
            RepositoryCallback<Task> callback
    ) {
        return runAsync(() -> getTask(taskId, userId), callback);
    }

    public AppExecutors.Cancellation createAsync(
            Task task,
            int userId,
            RepositoryCallback<Boolean> callback
    ) {
        return runAsync(() -> create(task, userId), callback);
    }

    public AppExecutors.Cancellation updateAsync(
            Task task,
            RepositoryCallback<Boolean> callback
    ) {
        return runAsync(() -> update(task), callback);
    }

    public AppExecutors.Cancellation deleteAsync(
            int taskId,
            int userId,
            RepositoryCallback<Boolean> callback
    ) {
        return runAsync(() -> delete(taskId, userId), callback);
    }

    @Override
    public void close() {
        closeWhenIdle(database::close);
    }
}
