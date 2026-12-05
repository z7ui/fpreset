package com.z7ui.fpreset;

import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.appbar.MaterialToolbar;

/** 全部复位记录。 */
public class HistoryActivity extends AppCompatActivity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_history);

        MaterialToolbar bar = findViewById(R.id.toolbar);
        bar.setNavigationOnClickListener(v -> finish());

        RecyclerView rv = findViewById(R.id.rv_all);
        rv.setLayoutManager(new LinearLayoutManager(this));
        EventAdapter adapter = new EventAdapter();
        rv.setAdapter(adapter);
        adapter.submit(Db.get(this).all(500));
    }
}
