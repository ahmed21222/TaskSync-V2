package com.example.tasksyncprojectmanagementapp;

public class User {
    private final int id;
    private String fullName;
    private final String email;
    private String phone;
    private String username;
    private final String firebaseUid;
    private final boolean passwordResetRequired;

    public User(int id, String fullName, String email, String phone, String username) {
        this(id, fullName, email, phone, username, null, false);
    }

    public User(
            int id,
            String fullName,
            String email,
            String phone,
            String username,
            String firebaseUid,
            boolean passwordResetRequired
    ) {
        this.id = id;
        this.fullName = fullName;
        this.email = email;
        this.phone = phone;
        this.username = username;
        this.firebaseUid = firebaseUid;
        this.passwordResetRequired = passwordResetRequired;
    }

    public int getId() { return id; }
    public String getFullName() { return fullName; }
    public String getEmail() { return email; }
    public String getPhone() { return phone; }
    public String getUsername() { return username; }
    public String getFirebaseUid() { return firebaseUid; }
    public boolean isPasswordResetRequired() { return passwordResetRequired; }

    public void setFullName(String fullName) { this.fullName = fullName; }
    public void setPhone(String phone) { this.phone = phone; }
    public void setUsername(String username) { this.username = username; }
}
