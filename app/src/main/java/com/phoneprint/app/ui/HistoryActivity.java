package com.phoneprint.app.ui;

import android.app.Activity;
import android.app.Dialog;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import com.phoneprint.app.R;
import com.phoneprint.app.print.PrintJobRecord;
import com.phoneprint.app.util.Ui;

import java.util.ArrayList;
import java.util.List;

/** 打印记录列表。 */
public class HistoryActivity extends Activity {

    private final List<PrintJobRecord> jobs = new ArrayList<>();
    private JobAdapter adapter;
    private PrintJobRecord.Store store;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_history);
        Ui.lightStatusBar(this);
        store = new PrintJobRecord.Store(this);

        ListView list = findViewById(R.id.list);
        View empty = findViewById(R.id.empty);
        adapter = new JobAdapter();
        list.setAdapter(adapter);
        list.setEmptyView(empty);

        findViewById(R.id.backBtn).setOnClickListener(v -> finish());
        findViewById(R.id.clearBtn).setOnClickListener(v -> confirmClear());

        reload();
    }

    private void reload() {
        jobs.clear();
        jobs.addAll(store.all());
        adapter.notifyDataSetChanged();
    }

    private void confirmClear() {
        if (jobs.isEmpty()) {
            Ui.toast(this, "没有记录");
            return;
        }
        final Dialog dialog = Ui.dialog(this, R.layout.dialog_result);
        ((ImageView) dialog.findViewById(R.id.resultIcon)).setImageResource(R.drawable.ic_trash);
        ((TextView) dialog.findViewById(R.id.resultTitle)).setText("清空打印记录？");
        ((TextView) dialog.findViewById(R.id.resultMessage)).setText("只删除本机的历史列表，不影响打印机上的任务。");
        TextView primary = dialog.findViewById(R.id.primaryBtn);
        primary.setText("清空");
        primary.setOnClickListener(v -> {
            dialog.dismiss();
            store.clear();
            reload();
        });
        TextView secondary = dialog.findViewById(R.id.secondaryBtn);
        secondary.setVisibility(View.VISIBLE);
        secondary.setText("取消");
        secondary.setOnClickListener(v -> dialog.dismiss());
        dialog.show();
    }

    private class JobAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return jobs.size();
        }

        @Override
        public Object getItem(int position) {
            return jobs.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View row = convertView;
            if (row == null) {
                row = LayoutInflater.from(HistoryActivity.this).inflate(R.layout.item_job, parent, false);
            }
            PrintJobRecord job = jobs.get(position);
            TextView name = row.findViewById(R.id.name);
            TextView meta = row.findViewById(R.id.meta);
            TextView status = row.findViewById(R.id.status);
            View dot = row.findViewById(R.id.dot);

            name.setText(job.name);
            String paper = job.paper == null || job.paper.isEmpty() ? "" : " · " + job.paper.split(" ")[0];
            meta.setText(job.printerName + paper + " · " + job.pages + " 页 · " + job.timeText());
            status.setText(job.ok ? "成功" : "失败");
            status.setTextColor(getResources().getColor(job.ok ? R.color.ok : R.color.warn));
            status.setOnClickListener(v -> {
                if (!job.ok && job.message != null && !job.message.isEmpty()) {
                    Ui.toast(HistoryActivity.this, job.message);
                }
            });
            Ui.setDot(dot, job.ok);
            return row;
        }
    }
}
