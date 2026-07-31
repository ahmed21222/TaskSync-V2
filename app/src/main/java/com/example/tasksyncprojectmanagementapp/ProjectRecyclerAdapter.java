package com.example.tasksyncprojectmanagementapp;

import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.example.tasksyncprojectmanagementapp.domain.ProjectStatus;

import java.util.ArrayList;
import java.util.List;

public class ProjectRecyclerAdapter
        extends RecyclerView.Adapter<ProjectRecyclerAdapter.ProjectViewHolder> {

    public interface OnProjectInteractionListener {
        void onProjectClick(Project project);
        void onProjectLongClick(Project project);
    }

    private final List<Project> projects = new ArrayList<>();
    private final OnProjectInteractionListener listener;

    public ProjectRecyclerAdapter(OnProjectInteractionListener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    public void submitList(List<Project> updatedProjects) {
        List<Project> newProjects = updatedProjects == null
                ? new ArrayList<>()
                : new ArrayList<>(updatedProjects);
        DiffUtil.DiffResult result = DiffUtil.calculateDiff(
                new ProjectDiffCallback(projects, newProjects));
        projects.clear();
        projects.addAll(newProjects);
        result.dispatchUpdatesTo(this);
    }

    @Override
    public long getItemId(int position) {
        return projects.get(position).getId();
    }

    @NonNull
    @Override
    public ProjectViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.row_project, parent, false);
        return new ProjectViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ProjectViewHolder holder, int position) {
        holder.bind(projects.get(position), listener);
    }

    @Override
    public int getItemCount() {
        return projects.size();
    }

    static class ProjectViewHolder extends RecyclerView.ViewHolder {

        private final View viewStatus;
        private final TextView title;
        private final TextView meta;
        private final TextView statusBadge;
        private final TextView progressText;
        private final ProgressBar progressBar;

        ProjectViewHolder(@NonNull View itemView) {
            super(itemView);
            viewStatus = itemView.findViewById(R.id.viewStatus);
            title = itemView.findViewById(R.id.tvProjectTitle);
            meta = itemView.findViewById(R.id.tvMeta);
            statusBadge = itemView.findViewById(R.id.tvProjectStatusBadge);
            progressText = itemView.findViewById(R.id.tvProgressPercent);
            progressBar = itemView.findViewById(R.id.progressBar);
        }

        void bind(Project project, OnProjectInteractionListener listener) {
            title.setText(project.getTitle());
            String memberCount = itemView.getResources().getQuantityString(
                    R.plurals.project_members_count,
                    project.getMembers(),
                    project.getMembers()
            );
            meta.setText(memberCount);
            statusBadge.setText(StatusDisplay.projectLabel(
                    itemView.getContext(),
                    project.getStatus()
            ));
            progressText.setText(itemView.getContext().getString(
                    R.string.progress_percent_format,
                    project.getProgress()
            ));
            progressBar.setProgress(project.getProgress());

            int statusColor;
            int statusBackground;
            int statusTextColor;
            switch (ProjectStatus.normalize(project.getStatus())) {
                case ProjectStatus.AT_RISK:
                    statusColor = R.color.status_error;
                    statusBackground = R.drawable.bg_status_overdue;
                    statusTextColor = R.color.on_status_error;
                    break;
                case ProjectStatus.COMPLETED:
                    statusColor = R.color.status_completed;
                    statusBackground = R.drawable.bg_status_completed;
                    statusTextColor = R.color.on_status_success;
                    break;
                case ProjectStatus.ARCHIVED:
                    statusColor = R.color.status_archived;
                    statusBackground = R.drawable.bg_status_archived;
                    statusTextColor = R.color.on_status_archived;
                    break;
                case ProjectStatus.ACTIVE:
                default:
                    statusColor = R.color.status_in_progress;
                    statusBackground = R.drawable.bg_status_in_progress;
                    statusTextColor = R.color.on_status_in_progress;
                    break;
            }
            int resolvedColor = ContextCompat.getColor(itemView.getContext(), statusColor);
            viewStatus.setBackgroundColor(resolvedColor);
            statusBadge.setBackgroundResource(statusBackground);
            statusBadge.setTextColor(ContextCompat.getColor(
                    itemView.getContext(),
                    statusTextColor
            ));
            int progressColor = ProjectStatus.matches(
                    project.getStatus(),
                    ProjectStatus.COMPLETED
            ) ? R.color.status_completed : R.color.status_in_progress;
            progressBar.setProgressTintList(ColorStateList.valueOf(
                    ContextCompat.getColor(itemView.getContext(), progressColor)
            ));

            itemView.setOnClickListener(v -> listener.onProjectClick(project));
            itemView.setOnLongClickListener(v -> {
                listener.onProjectLongClick(project);
                return true;
            });
        }
    }

    private static class ProjectDiffCallback extends DiffUtil.Callback {

        private final List<Project> oldList;
        private final List<Project> newList;

        ProjectDiffCallback(List<Project> oldList, List<Project> newList) {
            this.oldList = oldList;
            this.newList = newList;
        }

        @Override
        public int getOldListSize() {
            return oldList.size();
        }

        @Override
        public int getNewListSize() {
            return newList.size();
        }

        @Override
        public boolean areItemsTheSame(int oldItemPosition, int newItemPosition) {
            return oldList.get(oldItemPosition).getId()
                    == newList.get(newItemPosition).getId();
        }

        @Override
        public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
            Project oldProject = oldList.get(oldItemPosition);
            Project newProject = newList.get(newItemPosition);
            return oldProject.getTitle().equals(newProject.getTitle())
                    && oldProject.getMembers() == newProject.getMembers()
                    && oldProject.getProgress() == newProject.getProgress()
                    && oldProject.getStatus().equals(newProject.getStatus())
                    && oldProject.getUpdatedAt() == newProject.getUpdatedAt();
        }
    }
}
