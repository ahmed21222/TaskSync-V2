package com.example.tasksyncprojectmanagementapp;

import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class CalendarDayAdapter
        extends RecyclerView.Adapter<CalendarDayAdapter.CalendarDayViewHolder> {

    public interface OnDayClickListener {
        void onDayClick(CalendarDay day);
    }

    private final List<CalendarDay> days = new ArrayList<>();
    private final OnDayClickListener listener;
    private String selectedDate;

    public CalendarDayAdapter(OnDayClickListener listener) {
        this.listener = listener;
    }

    public void submitDays(List<CalendarDay> newDays, String selectedDate) {
        List<CalendarDay> updatedDays = newDays == null
                ? new ArrayList<>()
                : new ArrayList<>(newDays);
        DiffUtil.DiffResult result = DiffUtil.calculateDiff(
                new CalendarDayDiffCallback(
                        days,
                        updatedDays,
                        this.selectedDate,
                        selectedDate
                )
        );
        days.clear();
        days.addAll(updatedDays);
        this.selectedDate = selectedDate;
        result.dispatchUpdatesTo(this);
    }

    @NonNull
    @Override
    public CalendarDayViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.row_calendar_day, parent, false);
        return new CalendarDayViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull CalendarDayViewHolder holder, int position) {
        CalendarDay day = days.get(position);
        holder.bind(day, selectedDate != null && selectedDate.equals(day.getDateKey()), listener);
    }

    @Override
    public int getItemCount() {
        return days.size();
    }

    static class CalendarDayViewHolder extends RecyclerView.ViewHolder {

        private final TextView tvDayNumber;
        private final TextView tvTaskBadge;

        CalendarDayViewHolder(@NonNull View itemView) {
            super(itemView);
            tvDayNumber = itemView.findViewById(R.id.tvDayNumber);
            tvTaskBadge = itemView.findViewById(R.id.tvTaskBadge);
        }

        void bind(CalendarDay day, boolean selected, OnDayClickListener listener) {
            if (!day.hasDate()) {
                itemView.setVisibility(View.INVISIBLE);
                itemView.setOnClickListener(null);
                return;
            }

            itemView.setVisibility(View.VISIBLE);
            tvDayNumber.setText(String.valueOf(day.getDayNumber()));

            if (selected) {
                itemView.setBackgroundResource(R.drawable.bg_calendar_day_selected);
                tvDayNumber.setTextColor(
                        ContextCompat.getColor(itemView.getContext(), R.color.white));
            } else if (day.isToday()) {
                itemView.setBackgroundResource(R.drawable.bg_calendar_day_today);
                tvDayNumber.setTextColor(
                        ContextCompat.getColor(
                                itemView.getContext(),
                                R.color.interactive_emphasis
                        ));
            } else {
                itemView.setBackgroundResource(R.drawable.bg_calendar_day_default);
                tvDayNumber.setTextColor(
                        ContextCompat.getColor(itemView.getContext(), R.color.text_primary));
            }

            if (day.getTaskCount() > 0) {
                tvTaskBadge.setVisibility(View.VISIBLE);
                tvTaskBadge.setText(day.getTaskCount() > 99
                        ? itemView.getContext().getString(
                        R.string.calendar_task_count_overflow
                )
                        : String.valueOf(day.getTaskCount()));

                int badgeColor;
                int badgeTextColor;
                if (day.hasOverdueTask()) {
                    badgeColor = R.color.status_error;
                    badgeTextColor = R.color.on_status_error;
                } else if (day.hasHighPriorityTask()) {
                    badgeColor = R.color.status_warning;
                    badgeTextColor = R.color.on_status_warning;
                } else {
                    badgeColor = R.color.status_in_progress;
                    badgeTextColor = R.color.on_status_in_progress;
                }
                tvTaskBadge.setBackgroundTintList(ColorStateList.valueOf(
                        ContextCompat.getColor(itemView.getContext(), badgeColor)));
                tvTaskBadge.setTextColor(ContextCompat.getColor(
                        itemView.getContext(),
                        badgeTextColor
                ));
            } else {
                tvTaskBadge.setVisibility(View.GONE);
            }

            itemView.setOnClickListener(v -> listener.onDayClick(day));
        }
    }

    private static class CalendarDayDiffCallback extends DiffUtil.Callback {

        private final List<CalendarDay> oldDays;
        private final List<CalendarDay> newDays;
        private final String oldSelectedDate;
        private final String newSelectedDate;

        CalendarDayDiffCallback(
                List<CalendarDay> oldDays,
                List<CalendarDay> newDays,
                String oldSelectedDate,
                String newSelectedDate
        ) {
            this.oldDays = oldDays;
            this.newDays = newDays;
            this.oldSelectedDate = oldSelectedDate;
            this.newSelectedDate = newSelectedDate;
        }

        @Override
        public int getOldListSize() {
            return oldDays.size();
        }

        @Override
        public int getNewListSize() {
            return newDays.size();
        }

        @Override
        public boolean areItemsTheSame(int oldItemPosition, int newItemPosition) {
            CalendarDay oldDay = oldDays.get(oldItemPosition);
            CalendarDay newDay = newDays.get(newItemPosition);
            if (!oldDay.hasDate() || !newDay.hasDate()) {
                return !oldDay.hasDate()
                        && !newDay.hasDate()
                        && oldItemPosition == newItemPosition;
            }
            return Objects.equals(oldDay.getDateKey(), newDay.getDateKey());
        }

        @Override
        public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
            CalendarDay oldDay = oldDays.get(oldItemPosition);
            CalendarDay newDay = newDays.get(newItemPosition);
            return oldDay.getDayNumber() == newDay.getDayNumber()
                    && Objects.equals(oldDay.getDateKey(), newDay.getDateKey())
                    && oldDay.getTaskCount() == newDay.getTaskCount()
                    && oldDay.isToday() == newDay.isToday()
                    && oldDay.hasOverdueTask() == newDay.hasOverdueTask()
                    && oldDay.hasHighPriorityTask() == newDay.hasHighPriorityTask()
                    && isSelected(oldDay, oldSelectedDate)
                    == isSelected(newDay, newSelectedDate);
        }

        private static boolean isSelected(CalendarDay day, String selectedDate) {
            return day.hasDate() && Objects.equals(day.getDateKey(), selectedDate);
        }
    }
}
