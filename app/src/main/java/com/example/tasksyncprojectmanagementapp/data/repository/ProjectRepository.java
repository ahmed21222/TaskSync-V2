package com.example.tasksyncprojectmanagementapp.data.repository;

import android.content.Context;

import com.example.tasksyncprojectmanagementapp.Project;
import com.example.tasksyncprojectmanagementapp.data.local.AppDatabaseHelper;
import com.example.tasksyncprojectmanagementapp.data.local.ProjectDao;
import com.example.tasksyncprojectmanagementapp.data.local.SyncMetadataDao;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;

import java.util.List;

public final class ProjectRepository extends LocalRepositorySupport implements AutoCloseable {

    private final AppDatabaseHelper database;
    private final ProjectDao projectDao;

    public ProjectRepository(Context context) {
        database = new AppDatabaseHelper(context.getApplicationContext());
        projectDao = new ProjectDao(database, new SyncMetadataDao(database));
    }

    public List<Project> getProjects(int userId) {
        return projectDao.getUserProjects(userId);
    }

    public Project getProject(int projectId, int userId) {
        return projectDao.getProjectById(projectId, userId);
    }

    public boolean create(
            String title,
            int members,
            String status,
            int progress,
            int userId
    ) {
        return projectDao.addProject(title, members, status, progress, userId);
    }

    public boolean update(Project project) {
        return projectDao.updateProject(project);
    }

    public boolean delete(int projectId, int userId) {
        return projectDao.deleteProject(projectId, userId);
    }

    public AppExecutors.Cancellation getProjectsAsync(
            int userId,
            RepositoryCallback<List<Project>> callback
    ) {
        return runAsync(() -> getProjects(userId), callback);
    }

    public AppExecutors.Cancellation getProjectAsync(
            int projectId,
            int userId,
            RepositoryCallback<Project> callback
    ) {
        return runAsync(() -> getProject(projectId, userId), callback);
    }

    public AppExecutors.Cancellation createAsync(
            String title,
            int members,
            String status,
            int progress,
            int userId,
            RepositoryCallback<Boolean> callback
    ) {
        return runAsync(
                () -> create(title, members, status, progress, userId),
                callback
        );
    }

    public AppExecutors.Cancellation updateAsync(
            Project project,
            RepositoryCallback<Boolean> callback
    ) {
        return runAsync(() -> update(project), callback);
    }

    public AppExecutors.Cancellation deleteAsync(
            int projectId,
            int userId,
            RepositoryCallback<Boolean> callback
    ) {
        return runAsync(() -> delete(projectId, userId), callback);
    }

    @Override
    public void close() {
        closeWhenIdle(database::close);
    }
}
