package com.subx.studio;

import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.subx.studio.ui.EditorFragment;
import com.subx.studio.ui.SettingsFragment;
import com.subx.studio.ui.TranscribeFragment;

public class MainActivity extends AppCompatActivity {
    private Fragment fTranscribe, fEditor, fSettings, active;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        if (savedInstanceState == null) {
            fTranscribe = new TranscribeFragment();
            fEditor = new EditorFragment();
            fSettings = new SettingsFragment();
            getSupportFragmentManager().beginTransaction()
                    .add(R.id.fragmentContainer, fSettings, "settings").hide(fSettings)
                    .add(R.id.fragmentContainer, fEditor, "editor").hide(fEditor)
                    .add(R.id.fragmentContainer, fTranscribe, "transcribe")
                    .commit();
            active = fTranscribe;
        } else {
            fTranscribe = getSupportFragmentManager().findFragmentByTag("transcribe");
            fEditor = getSupportFragmentManager().findFragmentByTag("editor");
            fSettings = getSupportFragmentManager().findFragmentByTag("settings");
            active = fTranscribe;
        }
        BottomNavigationView bottomNav = findViewById(R.id.bottomNav);
        bottomNav.setOnItemSelectedListener(item -> {
            Fragment target = fTranscribe;
            int id = item.getItemId();
            if (id == R.id.nav_editor) target = fEditor;
            else if (id == R.id.nav_settings) target = fSettings;
            if (target != null && target != active) {
                FragmentTransaction ft = getSupportFragmentManager().beginTransaction();
                if (active != null) ft.hide(active);
                ft.show(target).commit();
                active = target;
            }
            return true;
        });
    }
}
