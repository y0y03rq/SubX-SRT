package com.subx.studio.ui;

import android.os.Bundle;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.subx.studio.R;
import com.subx.studio.ui.history.HistoryProFragment;
import com.subx.studio.ui.home.HomeProFragment;
import com.subx.studio.ui.settings.SettingsProFragment;
import com.subx.studio.ui.studio.StudioProFragment;

public class SubXStudioProActivity extends AppCompatActivity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_subx_pro);

        BottomNavigationView nav = findViewById(R.id.pro_bottom_nav);
        nav.setOnItemSelectedListener(item -> {
            Fragment target;
            int id = item.getItemId();
            if (id == R.id.nav_studio) target = new StudioProFragment();
            else if (id == R.id.nav_history) target = new HistoryProFragment();
            else if (id == R.id.nav_settings) target = new SettingsProFragment();
            else target = new HomeProFragment();
            getSupportFragmentManager().beginTransaction().replace(R.id.pro_fragment_container, target).commit();
            return true;
        });

        if (savedInstanceState == null) {
            nav.setSelectedItemId(R.id.nav_home);
        }
    }
}
