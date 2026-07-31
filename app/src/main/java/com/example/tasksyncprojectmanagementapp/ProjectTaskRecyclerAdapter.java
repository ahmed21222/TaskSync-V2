package com.example.tasksyncprojectmanagementapp;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.example.tasksyncprojectmanagementapp.domain.TaskPriority;
import com.example.tasksyncprojectmanagementapp.domain.TaskStatus;

import java.util.ArrayList;
import java.util.List;

public class ProjectTaskRecyclerAdapter
        extends RecyclerView.Adapter<ProjectTaskRecyclerAdapter.TaskViewHolder> {

    public interface OnTaskInteractionListener {
        void onTaskClick(Task task);
        void onTaskLongClick(Task task);
    }

    private final List<Task> tasks = new ArrayList<>();
    private final OnTaskInteractionListener listener;

    public ProjectTaskRecyclerAdapter(OnTaskInteractionListener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    public void submitList(List<Task> updatedTasks) {
        List<Task> newTasks = updatedTasks == null
                ? new ArrayList<>()
                : new ArrayList<>(updatedTasks);
        DiffUtil.DiffResult result = DiffUtil.calculateDiff(
                new TaskDiffCallback(tasks, newTasks));
        tasks.clear();
        tasks.addAll(newTasks);
        result.dispatchUpdatesTo(this);
    }

    @Override
    public long getItemId(int position) {
        return tasks.get(position).getId();
    }

    @NonNull
    @Override
    public TaskViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.row_task, parent, false);
        return new TaskViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull TaskViewHolder holder, int position) {
        holder.bind(tasks.get(position), listener);
    }

    @Override
    public int getItemCount() {
        return tasks.size();
    }

    static class TaskViewHolder extends RecyclerView.ViewHolder {

        private final TextView tvProjectTitle;
        private final TextView tvTaskTitle;
        private final TextView tvPriority;
        private final TextView tvSquad;
        private final TextView tvStatus;
        private final TextView tvDueDate;
        private final TextView tvAssignee;
        private final View priorityIndicator;

        TaskViewHolder(@NonNull View itemView) {
            super(itemView);
            tvProjectTitle = itemView.findViewById(R.id.tvProjectTitle);
            tvTaskTitle = itemView.findViewById(R.id.tvTaskTitle);
            tvPriority = itemView.findViewById(R.id.tvPriority);
            tvSquad = itemView.findViewById(R.id.tvSquad);
            tvStatus = itemView.findViewById(R.id.tvStatus);
            tvDueDate = itemView.findViewById(R.id.tvDueDate);
            tvAssignee = itemView.findViewById(R.id.tvAssignee);
            priorityIndicator = itemView.findViewById(R.id.priorityIndicator);
        }

        void bind(Task task, OnTaskInteractionListener listener) {
            tvProjectTitle.setText(task.getProjectTitle());
            tvTaskTitle.setText(task.getTitle());
            tvPriority.setText(StatusDisplay.priorityLabel(
                    itemView.getContext(),
                    task.getPriority()
            ));
            tvSquad.setText(task.getSquad());
            tvStatus.setText(StatusDisplay.taskLabel(
                    itemView.getContext(),
                    task.getStatus()
            ));
            tvDueDate.setText(task.getDueDate());
            tvAssignee.setText(task.getAssignee());

            int priorityTextColor;
            if (TaskPriority.matches(task.getPriority(), TaskPriority.HIGH)) {
                tvPriority.setBackgroundResource(R.drawable.bg_priority_high);
                priorityIndicator.setBackgroundColor(
                        ContextCompat.getColor(itemView.getContext(), R.color.error));
                priorityTextColor = R.color.on_priority_high;
            } else if (TaskPriority.matches(
                    task.getPriority(),
                    TaskPriority.MEDIUM
            )) {
                tvPriority.setBackgroundResource(R.drawable.bg_priority_medium);
                priorityIndicator.setBackgroundColor(
                        ContextCompat.getColor(itemView.getContext(), R.color.warning));
                priorityTextColor = R.color.on_priority_medium;
            } else {
                tvPriority.setBackgroundResource(R.drawable.bg_priority_low);
                priorityIndicator.setBackgroundColor(
                        ContextCompat.getColor(itemView.getContext(), R.color.success));
                priorityTextColor = R.color.on_priority_low;
            }
            tvPriority.setTextColor(ContextCompat.getColor(
                    itemView.getContext(),
                    priorityTextColor
            ));

            int statusBackground;
            int statusTextColor;
            switch (TaskStatus.normalize(task.getStatus())) {
                case TaskStatus.IN_PROGRESS:
                    statusBackground = R.drawable.bg_status_in_progress;
                    statusTextColor = R.color.on_status_in_progress;
                    break;
                case TaskStatus.COMPLETED:
                    statusBackground = R.drawable.bg_status_completed;
                    statusTextColor = R.color.on_status_success;
                    break;
                case TaskStatus.OVERDUE:
                    statusBackground = R.drawable.bg_status_overdue;
                    statusTextColor = R.color.on_status_error;
                    break;
                case TaskStatus.PENDING:
                default:
                    statusBackground = R.drawable.bg_status_pending;
                    statusTextColor = R.color.on_status_warning;
                    break;
            }
            tvStatus.setBackgroundResource(statusBackground);
            tvStatus.setTextColor(ContextCompat.getColor(
                    itemView.getContext(),
                    statusTextColor
            ));

            itemView.setOnClickListener(v -> listener.onTaskClick(task));
            itemView.setOnLongClickListener(v -> {
                listener.onTaskLongClick(task);
                return true;
            });
        }
    }

    private static class TaskDiffCallback extends DiffUtil.Callback {

        private final List<Task> oldList;
        private final List<Task> newList;

        TaskDiffCallback(List<Task> oldList, List<Task> newList) {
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
            return oldList.get(oldItemPosition).getId() == newList.get(newItemPosition).getId();
        }

        @Override
        public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
            Task oldTask = oldList.get(oldItemPosition);
            Task newTask = newList.get(newItemPosition);
            return oldTask.getTitle().equals(newTask.getTitle())
                    && oldTask.getProjectId() == newTask.getProjectId()
                    && oldTask.getStatus().equals(newTask.getStatus())
                    && oldTask.getDueDate().equals(newTask.getDueDate())
                    && oldTask.getPriority().equals(newTask.getPriority())
                    && oldTask.getAssignee().equals(newTask.getAssignee())
                    && oldTask.getUpdatedAt() == newTask.getUpdatedAt();
        }
    }
}
