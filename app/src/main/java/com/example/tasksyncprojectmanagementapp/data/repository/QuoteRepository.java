package com.example.tasksyncprojectmanagementapp.data.repository;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.example.tasksyncprojectmanagementapp.data.api.ZenQuote;
import com.example.tasksyncprojectmanagementapp.data.api.ZenQuotesApiService;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

public class QuoteRepository {

    public static final long CACHE_VALIDITY_MS = TimeUnit.HOURS.toMillis(6);

    private static final String BASE_URL = "https://zenquotes.io/";
    private static final String PREFERENCES_NAME = "zen_quotes_preferences";
    private static final String KEY_CACHE_JSON = "zen_quotes_cache_json";
    private static final String KEY_CACHE_TIME = "zen_quotes_cache_time";
    private static final String KEY_CACHE_INDEX = "zen_quotes_cache_index";
    private static final Type QUOTE_LIST_TYPE =
            new TypeToken<List<ZenQuote>>() { }.getType();

    private final Context applicationContext;
    private final SharedPreferences preferences;
    private final Gson gson;
    private final ZenQuotesApiService apiService;

    private List<ZenQuote> cachedQuotes;
    private int currentIndex;
    private Call<List<ZenQuote>> activeCall;

    public QuoteRepository(@NonNull Context context) {
        applicationContext = context.getApplicationContext();
        preferences = applicationContext.getSharedPreferences(
                PREFERENCES_NAME,
                Context.MODE_PRIVATE
        );
        gson = new Gson();

        OkHttpClient httpClient = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS)
                .build();

        Retrofit retrofit = new Retrofit.Builder()
                .baseUrl(BASE_URL)
                .client(httpClient)
                .addConverterFactory(GsonConverterFactory.create(gson))
                .build();
        apiService = retrofit.create(ZenQuotesApiService.class);

        cachedQuotes = loadCachedQuotes();
        currentIndex = normalizedIndex(
                preferences.getInt(KEY_CACHE_INDEX, 0),
                cachedQuotes.size()
        );
    }

    @Nullable
    public ZenQuote getCurrentQuote() {
        return quoteForFailure(cachedQuotes, currentIndex);
    }

    @Nullable
    public ZenQuote getNextQuote() {
        if (cachedQuotes.isEmpty()) {
            return null;
        }
        currentIndex = nextIndex(currentIndex, cachedQuotes.size());
        preferences.edit().putInt(KEY_CACHE_INDEX, currentIndex).apply();
        return cachedQuotes.get(currentIndex);
    }

    public boolean hasFreshCache() {
        long cacheTime = preferences.getLong(KEY_CACHE_TIME, 0L);
        return !cachedQuotes.isEmpty()
                && isCacheFresh(cacheTime, System.currentTimeMillis());
    }

    public boolean isRequestInFlight() {
        return activeCall != null;
    }

    public void refreshQuotes(@NonNull QuoteCallback callback) {
        if (activeCall != null) {
            return;
        }
        if (!isInternetAvailable()) {
            callback.onFailure(getCurrentQuote());
            return;
        }

        activeCall = apiService.getQuotes();
        activeCall.enqueue(new Callback<List<ZenQuote>>() {
            @Override
            public void onResponse(
                    @NonNull Call<List<ZenQuote>> call,
                    @NonNull Response<List<ZenQuote>> response
            ) {
                if (call != activeCall) {
                    return;
                }
                activeCall = null;
                if (!response.isSuccessful()) {
                    callback.onFailure(getCurrentQuote());
                    return;
                }

                List<ZenQuote> quotes = normalizeQuotes(response.body());
                if (quotes.isEmpty()) {
                    callback.onFailure(getCurrentQuote());
                    return;
                }

                cachedQuotes = quotes;
                currentIndex = 0;
                preferences.edit()
                        .putString(KEY_CACHE_JSON, gson.toJson(quotes, QUOTE_LIST_TYPE))
                        .putLong(KEY_CACHE_TIME, System.currentTimeMillis())
                        .putInt(KEY_CACHE_INDEX, currentIndex)
                        .apply();
                callback.onSuccess(cachedQuotes.get(currentIndex));
            }

            @Override
            public void onFailure(
                    @NonNull Call<List<ZenQuote>> call,
                    @NonNull Throwable throwable
            ) {
                if (call != activeCall) {
                    return;
                }
                activeCall = null;
                if (!call.isCanceled()) {
                    callback.onFailure(getCurrentQuote());
                }
            }
        });
    }

    public void cancel() {
        if (activeCall != null) {
            activeCall.cancel();
            activeCall = null;
        }
    }

    private boolean isInternetAvailable() {
        ConnectivityManager manager = (ConnectivityManager) applicationContext
                .getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager == null) {
            return false;
        }
        Network network = manager.getActiveNetwork();
        if (network == null) {
            return false;
        }
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        return capabilities != null
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    private List<ZenQuote> loadCachedQuotes() {
        String json = preferences.getString(KEY_CACHE_JSON, "");
        return parseQuotesJson(json);
    }

    static List<ZenQuote> parseQuotesJson(@Nullable String json) {
        if (json == null || json.trim().isEmpty()) {
            return Collections.emptyList();
        }
        try {
            List<ZenQuote> quotes = new Gson().fromJson(json, QUOTE_LIST_TYPE);
            return normalizeQuotes(quotes);
        } catch (RuntimeException exception) {
            return Collections.emptyList();
        }
    }

    static List<ZenQuote> normalizeQuotes(@Nullable List<ZenQuote> quotes) {
        if (quotes == null || quotes.isEmpty()) {
            return Collections.emptyList();
        }
        List<ZenQuote> validQuotes = new ArrayList<>();
        for (ZenQuote quote : quotes) {
            if (quote != null && !quote.getQuote().isEmpty()) {
                validQuotes.add(quote);
            }
        }
        return validQuotes;
    }

    static int nextIndex(int current, int size) {
        if (size <= 0) {
            return 0;
        }
        return (normalizedIndex(current, size) + 1) % size;
    }

    static int normalizedIndex(int index, int size) {
        if (size <= 0 || index < 0 || index >= size) {
            return 0;
        }
        return index;
    }

    static boolean isCacheFresh(long cacheTime, long currentTime) {
        long age = currentTime - cacheTime;
        return cacheTime > 0L && age >= 0L && age < CACHE_VALIDITY_MS;
    }

    @Nullable
    static ZenQuote quoteForFailure(@Nullable List<ZenQuote> cached, int index) {
        List<ZenQuote> validQuotes = normalizeQuotes(cached);
        if (validQuotes.isEmpty()) {
            return null;
        }
        return validQuotes.get(normalizedIndex(index, validQuotes.size()));
    }

    public interface QuoteCallback {
        void onSuccess(@NonNull ZenQuote quote);

        void onFailure(@Nullable ZenQuote cachedQuote);
    }
}
