package com.example.ambulancedispatchnetwork;

import android.content.Intent;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

public class LoginActivity extends AppCompatActivity {

    private EditText nameEditText;
    private EditText phoneEditText;
    private Button loginButton;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_login);

        nameEditText = findViewById(R.id.nameEditText);
        phoneEditText = findViewById(R.id.phoneEditText);
        loginButton = findViewById(R.id.loginButton);

        loginButton.setOnClickListener(v -> {
            String name = nameEditText.getText().toString().trim();
            String phone = phoneEditText.getText().toString().trim();

            if (name.isEmpty()) {
                nameEditText.setError("Name is required");
                return;
            }

            if (phone.isEmpty()) {
                phoneEditText.setError("Phone number is required");
                return;
            }

            if (phone.length() < 10) {
                phoneEditText.setError("Enter a valid phone number");
                return;
            }

            Toast.makeText(this, "Welcome, " + name, Toast.LENGTH_SHORT).show();

            Intent intent = new Intent(LoginActivity.this, MainActivity.class);
            intent.putExtra("user_name", name);
            intent.putExtra("user_phone", phone);
            startActivity(intent);
            finish();
        });
    }
}