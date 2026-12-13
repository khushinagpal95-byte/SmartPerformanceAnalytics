package com.analytics.concurrent;

import com.analytics.generic.Repository;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Remembers the latest background tasks so the dashboard can show them.
 * Uses the generic Repository (ID = String, T = TaskInfo). Several threads register and read tasks,
 * so every method is synchronized (the Repository itself is not thread safe).
 */
public class TaskMonitor {
    private static final int KEEP_LAST = 40;

    private final Repository<String, TaskInfo> tasks = new Repository<>(TaskInfo::getId);
    private final AtomicLong counter = new AtomicLong();   // atomic: safe increment without synchronized

    public TaskInfo register(String type, String mechanism) {
        String id = "T" + String.format("%04d", counter.incrementAndGet());
        TaskInfo info = new TaskInfo(id, type, mechanism);
        synchronized (this) {
            tasks.store(info);
            // keep the list short: forget the oldest FINISHED tasks
            List<TaskInfo> all = tasks.findAll();
            int extra = all.size() - KEEP_LAST;
            for (TaskInfo old : all) {
                if (extra <= 0) {
                    break;
                }
                if (old.isFinished()) {
                    tasks.remove(old.getId());
                    extra--;
                }
            }
        }
        return info;
    }

    public synchronized Optional<TaskInfo> find(String id) {
        return tasks.get(id);
    }

    /** Newest task first. */
    public synchronized List<TaskInfo> latestFirst() {
        List<TaskInfo> list = new ArrayList<>(tasks.findAll());
        list.sort(Comparator.comparing(TaskInfo::getId).reversed());
        return list;
    }

    public synchronized long count(TaskStatus status) {
        return tasks.findWhere(t -> t.getStatus() == status).size();
    }
}
