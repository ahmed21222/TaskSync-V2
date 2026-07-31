package com.example.tasksyncprojectmanagementapp;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.airbnb.lottie.LottieAnimationView;
import com.example.tasksyncprojectmanagementapp.data.api.ZenQuote;
import com.example.tasksyncprojectmanagementapp.data.repository.ProjectRepository;
import com.example.tasksyncprojectmanagementapp.data.repository.QuoteRepository;
import com.example.tasksyncprojectmanagementapp.data.repository.RepositoryCallback;
import com.example.tasksyncprojectmanagementapp.data.repository.SyncRepository;
import com.example.tasksyncprojectmanagementapp.domain.ProjectStatus;
import com.example.tasksyncprojectmanagementapp.sync.SyncScheduler;
import com.example.tasksyncprojectmanagementapp.sync.SyncState;
import com.example.tasksyncprojectmanagementapp.util.AppExecutors;
import com.example.tasksyncprojectmanagementapp.util.AnimationPolicy;
import com.example.tasksyncprojectmanagementapp.util.TaskSyncAnimations;
import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public class ProjectListActivity extends AppCompatActivity
        implements ProjectRecyclerAdapter.OnProjectInteractionListener {

    private enum ProjectView {
        ALL,
        ACTIVE,
        COMPLETED,
        AT_RISK,
        HIGHEST_PROGRESS,
        RECENTLY_UPDATED
    }

    private RecyclerView rvProjects;
    private View tvEmptyProjects;
    private TextView tvEmptyProjectsTitle;
    private TextView tvEmptyProjectsSubtitle;
    private LottieAnimationView emptyProjectsAnimation;
    private TextView tvSyncStatus;
    private Button btnCreateProject;
    private Button btnFilters;
    private EditText etSearch;
    private ImageButton btnProfile;
    private LinearLayout navTasks;
    private LinearLayout navCalendar;
    private TextView tvQuote;
    private TextView tvQuoteAuthor;
    private TextView tvZenQuotesAttribution;
    private ProgressBar quoteProgress;
    private MaterialButton btnNewQuote;

    private ProjectRecyclerAdapter adapter;
    private ProjectRepository projectRepository;
    private QuoteRepository quoteRepository;
    private AppExecutors.Cancellation activeOperation;
    private List<Project> currentProjects = new ArrayList<>();
    private ProjectView selectedView = ProjectView.ALL;
    private String searchQuery = "";
    private int userId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_project_list);

        projectRepository = new ProjectRepository(this);
        userId = new SessionManager(this).getUserId();

        rvProjects = findViewById(R.id.rvProjects);
        tvEmptyProjects = findViewById(R.id.tvEmptyProjects);
        tvSyncStatus = findViewById(R.id.tvSyncStatus);
        btnCreateProject = findViewById(R.id.btnCreateProject);
        btnFilters = findViewById(R.id.btnFilters);
        etSearch = findViewById(R.id.etSearch);
        btnProfile = findViewById(R.id.btnProfile);
        navTasks = findViewById(R.id.navTasks);
        navCalendar = findViewById(R.id.navCalendar);
        tvQuote = findViewById(R.id.tvQuote);
        tvQuoteAuthor = findViewById(R.id.tvQuoteAuthor);
        tvZenQuotesAttribution = findViewById(R.id.tvZenQuotesAttribution);
        quoteProgress = findViewById(R.id.quoteProgress);
        btnNewQuote = findViewById(R.id.btnNewQuote);
        tvEmptyProjectsTitle = findViewById(R.id.tvEmptyStateTitle);
        tvEmptyProjectsSubtitle = findViewById(R.id.tvEmptyStateSubtitle);
        emptyProjectsAnimation = findViewById(R.id.emptyStateAnimation);
        emptyProjectsAnimation.setAnimation(R.raw.empty_projects_animation);

        adapter = new ProjectRecyclerAdapter(this);
        rvProjects.setLayoutManager(new LinearLayoutManager(this));
        rvProjects.setAdapter(adapter);
        TaskSyncAnimations.configureRecyclerView(rvProjects);
        TaskSyncAnimations.applyPressAnimation(btnCreateProject);
        TaskSyncAnimations.applyPressAnimation(btnNewQuote);

        btnProfile.setOnClickListener(v ->
                startActivity(new Intent(this, ProfileActivity.class)));
        btnCreateProject.setOnClickListener(v -> showCreateProjectSheet());
        navTasks.setOnClickListener(v ->
                startActivity(new Intent(this, TaskManagementActivity.class)));
        navCalendar.setOnClickListener(v ->
                startActivity(new Intent(this, CalendarActivity.class)));
        btnFilters.setOnClickListener(v -> showProjectFilters());
        initializeQuoteCard();

        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s.toString().trim().toLowerCase(Locale.getDefault());
                applyProjectView();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });

        getSupportFragmentManager().setFragmentResultListener(
                ProjectActionFragment.RESULT_KEY,
                this,
                (requestKey, result) -> {
                    if (result.getBoolean(ProjectActionFragment.RESULT_CHANGED, false)) {
                        refreshProjectList();
                    }
                }
        );
        observeSynchronization();
        refreshProjectList();
    }

    private void initializeQuoteCard() {
        quoteRepository = new QuoteRepository(this);
        setupZenQuotesAttribution();

        btnNewQuote.setOnClickListener(v -> {
            if (quoteRepository == null || quoteRepository.isRequestInFlight()) {
                return;
            }
            ZenQuote nextQuote = quoteRepository.getNextQuote();
            if (nextQuote != null) {
                showQuote(nextQuote);
                TaskSyncAnimations.animateButtonIconRotation(btnNewQuote);
            } else {
                refreshQuotes();
            }
        });

        ZenQuote cachedQuote = quoteRepository.getCurrentQuote();
        if (cachedQuote != null) {
            showQuote(cachedQuote);
        }
        if (!quoteRepository.hasFreshCache()) {
            refreshQuotes();
        } else {
            setQuoteLoading(false, true);
        }
    }

    private void refreshQuotes() {
        if (quoteRepository == null || quoteRepository.isRequestInFlight()) {
            return;
        }
        boolean hasCachedQuote = quoteRepository.getCurrentQuote() != null;
        setQuoteLoading(true, hasCachedQuote);
        quoteRepository.refreshQuotes(new QuoteRepository.QuoteCallback() {
            @Override
            public void onSuccess(@NonNull ZenQuote quote) {
                if (!isUiActive()) {
                    return;
                }
                showQuote(quote);
                setQuoteLoading(false, true);
            }

            @Override
            public void onFailure(ZenQuote cachedQuote) {
                if (!isUiActive()) {
                    return;
                }
                if (cachedQuote != null) {
                    showQuote(cachedQuote);
                    Toast.makeText(
                            ProjectListActivity.this,
                            R.string.showing_last_saved_quote,
                            Toast.LENGTH_SHORT
                    ).show();
                } else {
                    showLocalFallbackQuote();
                    Toast.makeText(
                            ProjectListActivity.this,
                            R.string.unable_to_load_new_quote,
                            Toast.LENGTH_SHORT
                    ).show();
                }
                setQuoteLoading(false, cachedQuote != null);
            }
        });
    }

    private void setQuoteLoading(boolean loading, boolean hasQuote) {
        quoteProgress.setVisibility(loading ? View.VISIBLE : View.GONE);
        btnNewQuote.setEnabled(!loading);
        if (loading && !hasQuote) {
            tvQuote.setText(R.string.loading_quote);
            tvQuoteAuthor.setVisibility(View.INVISIBLE);
        }
    }

    private void showQuote(@NonNull ZenQuote quote) {
        String quoteText = quote.getQuote();
        String author = quote.getAuthor();
        tvQuote.setText(quoteText.isEmpty()
                ? getString(R.string.default_motivational_quote)
                : quoteText);
        tvQuoteAuthor.setText(getString(
                R.string.quote_author_format,
                author.isEmpty() ? getString(R.string.unknown_author) : author
        ));
        tvQuoteAuthor.setVisibility(View.VISIBLE);
    }

    private void showLocalFallbackQuote() {
        tvQuote.setText(R.string.default_motivational_quote);
        tvQuoteAuthor.setText(getString(
                R.string.quote_author_format,
                getString(R.string.unknown_author)
        ));
        tvQuoteAuthor.setVisibility(View.VISIBLE);
    }

    private void setupZenQuotesAttribution() {
        String attribution = getString(R.string.zenquotes_attribution);
        String linkText = getString(R.string.zenquotes_name);
        int linkStart = attribution.indexOf(linkText);
        if (linkStart < 0) {
            tvZenQuotesAttribution.setText(attribution);
            tvZenQuotesAttribution.setOnClickListener(v -> openZenQuotesWebsite());
            return;
        }

        SpannableString spannable = new SpannableString(attribution);
        spannable.setSpan(
                new ClickableSpan() {
                    @Override
                    public void onClick(@NonNull View widget) {
                        openZenQuotesWebsite();
                    }

                    @Override
                    public void updateDrawState(@NonNull TextPaint drawState) {
                        super.updateDrawState(drawState);
                        drawState.setColor(getColor(R.color.interactive_emphasis));
                        drawState.setUnderlineText(true);
                    }
                },
                linkStart,
                linkStart + linkText.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        );
        tvZenQuotesAttribution.setText(spannable);
        tvZenQuotesAttribution.setMovementMethod(LinkMovementMethod.getInstance());
        tvZenQuotesAttribution.setHighlightColor(getColor(android.R.color.transparent));
    }

    private void openZenQuotesWebsite() {
        Intent intent = new Intent(
                Intent.ACTION_VIEW,
                Uri.parse(getString(R.string.zenquotes_url))
        );
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException exception) {
            showUnableToOpenZenQuotes();
        }
    }

    private void showUnableToOpenZenQuotes() {
        Toast.makeText(
                this,
                R.string.unable_to_open_zenquotes,
                Toast.LENGTH_SHORT
        ).show();
    }

    private boolean isUiActive() {
        return !isFinishing() && !isDestroyed();
    }

    private void showCreateProjectSheet() {
        String tag = "create_project";
        if (getSupportFragmentManager().findFragmentByTag(tag) == null) {
            ProjectActionFragment.newCreateInstance()
                    .show(getSupportFragmentManager(), tag);
        }
    }

    private void showProjectFilters() {
        ProjectView[] views = ProjectView.values();
        String[] labels = new String[views.length];
        for (int i = 0; i < views.length; i++) {
            labels[i] = projectViewLabel(views[i]);
        }

        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.project_view)
                .setSingleChoiceItems(labels, selectedView.ordinal(), (dialog, which) -> {
                    selectedView = views[which];
                    btnFilters.setText(selectedView == ProjectView.ALL
                            ? getString(R.string.filters)
                            : projectViewLabel(selectedView));
                    applyProjectView();
                    dialog.dismiss();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private String projectViewLabel(ProjectView view) {
        switch (view) {
            case ACTIVE:
                return getString(R.string.status_project_active);
            case COMPLETED:
                return getString(R.string.status_project_completed);
            case AT_RISK:
                return getString(R.string.status_project_at_risk);
            case HIGHEST_PROGRESS:
                return getString(R.string.highest_progress);
            case RECENTLY_UPDATED:
                return getString(R.string.recently_updated);
            case ALL:
            default:
                return getString(R.string.all_projects);
        }
    }

    private void refreshProjectList() {
        if (userId == -1) {
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }
        cancelActiveOperation();
        activeOperation = projectRepository.getProjectsAsync(
                userId,
                new RepositoryCallback<List<Project>>() {
                    @Override
                    public void onSuccess(List<Project> projects) {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        currentProjects = projects == null ? new ArrayList<>() : projects;
                        applyProjectView();
                    }

                    @Override
                    public void onError() {
                        if (!isFinishing() && !isDestroyed()) {
                            Toast.makeText(
                                    ProjectListActivity.this,
                                    R.string.unable_to_load_projects,
                                    Toast.LENGTH_LONG
                            ).show();
                        }
                    }
                }
        );
    }

    private void applyProjectView() {
        List<Project> result = new ArrayList<>();
        for (Project project : currentProjects) {
            boolean matchesSearch = searchQuery.isEmpty()
                    || project.getTitle().toLowerCase(Locale.getDefault()).contains(searchQuery);
            if (!matchesSearch) {
                continue;
            }

            boolean matchesView;
            switch (selectedView) {
                case ACTIVE:
                    matchesView = ProjectStatus.matches(
                            project.getStatus(),
                            ProjectStatus.ACTIVE
                    );
                    break;
                case COMPLETED:
                    matchesView = ProjectStatus.matches(
                            project.getStatus(),
                            ProjectStatus.COMPLETED
                    );
                    break;
                case AT_RISK:
                    matchesView = ProjectStatus.matches(
                            project.getStatus(),
                            ProjectStatus.AT_RISK
                    );
                    break;
                default:
                    matchesView = true;
                    break;
            }
            if (matchesView) {
                result.add(project);
            }
        }

        if (selectedView == ProjectView.HIGHEST_PROGRESS) {
            result.sort(Comparator.comparingInt(Project::getProgress).reversed());
        } else if (selectedView == ProjectView.RECENTLY_UPDATED) {
            result.sort(Comparator.comparingLong(Project::getUpdatedAt).reversed());
        }

        adapter.submitList(result);
        boolean isEmpty = AnimationPolicy.shouldShowEmptyState(result.size());
        if (isEmpty) {
            boolean hasNoProjects = currentProjects.isEmpty();
            tvEmptyProjectsTitle.setText(hasNoProjects
                    ? R.string.no_projects_currently
                    : R.string.no_projects_match_this_view);
            tvEmptyProjectsSubtitle.setVisibility(
                    hasNoProjects ? View.VISIBLE : View.GONE
            );
            if (hasNoProjects) {
                tvEmptyProjectsSubtitle.setText(R.string.add_first_project_to_begin);
            }
            TaskSyncAnimations.playLottie(emptyProjectsAnimation);
        } else {
            TaskSyncAnimations.stopLottie(emptyProjectsAnimation);
        }
        tvEmptyProjects.setVisibility(isEmpty ? View.VISIBLE : View.GONE);
        rvProjects.setVisibility(isEmpty ? View.GONE : View.VISIBLE);
    }

    private void showDeleteConfirmDialog(Project project) {
        DialogVisuals.showDestructive(
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(R.string.delete_project)
                .setMessage(getString(
                        R.string.delete_project_named_confirmation,
                        project.getTitle()
                ))
                .setPositiveButton(
                        R.string.delete,
                        (dialog, which) -> deleteProject(project.getId())
                )
                .setNegativeButton(R.string.cancel, null)
        );
    }

    private void deleteProject(int projectId) {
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
                            showDeleteFailure();
                            return;
                        }
                        Toast.makeText(
                                ProjectListActivity.this,
                                R.string.project_deleted,
                                Toast.LENGTH_SHORT
                        ).show();
                        SyncScheduler.requestImmediate(ProjectListActivity.this);
                        TaskNotificationScheduler.requestImmediateCheck(
                                ProjectListActivity.this
                        );
                        refreshProjectList();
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
            Toast.makeText(this, R.string.unable_to_delete_project, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onProjectClick(Project project) {
        Intent intent = new Intent(this, ProjectDetailsActivity.class);
        intent.putExtra(ProjectDetailsActivity.EXTRA_PROJECT_ID, project.getId());
        startActivity(intent);
    }

    @Override
    public void onProjectLongClick(Project project) {
        showDeleteConfirmDialog(project);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (projectRepository != null) {
            refreshProjectList();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (emptyProjectsAnimation != null
                && tvEmptyProjects != null
                && tvEmptyProjects.getVisibility() == View.VISIBLE) {
            TaskSyncAnimations.playLottie(emptyProjectsAnimation);
        }
    }

    @Override
    protected void onStop() {
        if (emptyProjectsAnimation != null) {
            TaskSyncAnimations.stopLottie(emptyProjectsAnimation);
        }
        super.onStop();
    }

    private void observeSynchronization() {
        SyncRepository.getInstance(this).getState().observe(this, state -> {
            if (state.getPhase() == SyncState.Phase.SYNCING) {
                SyncStatusUi.showSyncing(tvSyncStatus);
            } else if (state.getPhase() == SyncState.Phase.FINISHED) {
                SyncStatusUi.showResult(tvSyncStatus, state.getResult());
                if (state.getResult().isSuccessful()
                        || state.getResult().getDownloadedRecords() > 0) {
                    refreshProjectList();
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
        if (quoteRepository != null) {
            quoteRepository.cancel();
            quoteRepository = null;
        }
        if (emptyProjectsAnimation != null) {
            TaskSyncAnimations.stopLottie(emptyProjectsAnimation);
        }
        if (projectRepository != null) {
            projectRepository.close();
            projectRepository = null;
        }
        super.onDestroy();
    }
}
