package com.example.tasksyncprojectmanagementapp.data.api;

import com.google.gson.annotations.SerializedName;

public class ZenQuote {

    @SerializedName("q")
    private String quote;

    @SerializedName("a")
    private String author;

    public ZenQuote(String quote, String author) {
        this.quote = quote;
        this.author = author;
    }

    public String getQuote() {
        return quote == null ? "" : quote.trim();
    }

    public String getAuthor() {
        return author == null ? "" : author.trim();
    }
}
