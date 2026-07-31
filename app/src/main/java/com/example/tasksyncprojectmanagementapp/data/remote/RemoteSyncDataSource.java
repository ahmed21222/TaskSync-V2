package com.example.tasksyncprojectmanagementapp.data.remote;

import java.util.List;

/**
 * Injectable synchronization boundary so conflict/retry behavior can be
 * exercised with deterministic test doubles instead of live Firebase.
 */
public interface RemoteSyncDataSource {

    String getCurrentUid();

    List<RemoteProjectSnapshot> fetchProjects(String uid)
            throws RemoteDataException;

    List<RemoteTaskSnapshot> fetchTasks(String uid)
            throws RemoteDataException;

    void writeProjects(String uid, List<RemoteProjectSnapshot> projects)
            throws RemoteDataException;

    void writeTasks(String uid, List<RemoteTaskSnapshot> tasks)
            throws RemoteDataException;
}
