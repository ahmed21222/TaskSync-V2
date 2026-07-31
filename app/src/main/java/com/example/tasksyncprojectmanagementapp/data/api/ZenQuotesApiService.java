package com.example.tasksyncprojectmanagementapp.data.api;

import java.util.List;

import retrofit2.Call;
import retrofit2.http.GET;

public interface ZenQuotesApiService {

    @GET("api/quotes")
    Call<List<ZenQuote>> getQuotes();
}
