package com.z7ui.fpreset;

import android.text.format.DateFormat;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

public class EventAdapter extends RecyclerView.Adapter<EventAdapter.VH> {

    private final List<Db.Event> items = new ArrayList<>();

    public void submit(List<Db.Event> list) {
        items.clear();
        if (list != null) {
            items.addAll(list);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_event, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        Db.Event e = items.get(position);
        h.title.setText(titleOf(e));
        h.time.setText(DateFormat.format("MM-dd HH:mm", new Date(e.ts)).toString());
    }

    private String titleOf(Db.Event e) {
        switch (e.kind) {
            case "reset":
                return "指纹复位 · " + e.trigger + (e.ok == 1 ? "" : "（失败）");
            case "sf_open":
                return "打开安全文件夹";
            case "sf_leave":
                return "离开安全文件夹";
            default:
                return e.kind;
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView time;
        final View dot;

        VH(@NonNull View itemView) {
            super(itemView);
            title = itemView.findViewById(R.id.tv_event_title);
            time = itemView.findViewById(R.id.tv_event_time);
            dot = itemView.findViewById(R.id.v_dot);
        }
    }
}
