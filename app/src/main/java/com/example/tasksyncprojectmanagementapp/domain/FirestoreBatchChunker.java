package com.example.tasksyncprojectmanagementapp.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Splits mutations into immutable batches with headroom below Firestore's hard write limit.
 */
public final class FirestoreBatchChunker {

    public static final int DEFAULT_BATCH_SIZE = 400;
    public static final int MAX_SAFE_BATCH_SIZE = 400;

    private FirestoreBatchChunker() {
    }

    public static <T> List<List<T>> chunk(List<T> items) {
        return chunk(items, DEFAULT_BATCH_SIZE);
    }

    public static <T> List<List<T>> chunk(List<T> items, int batchSize) {
        Objects.requireNonNull(items, "items");
        if (batchSize < 1 || batchSize > MAX_SAFE_BATCH_SIZE) {
            throw new IllegalArgumentException(
                    "batchSize must be between 1 and " + MAX_SAFE_BATCH_SIZE
            );
        }
        if (items.isEmpty()) {
            return Collections.emptyList();
        }

        int expectedBatchCount = ((items.size() - 1) / batchSize) + 1;
        List<List<T>> result = new ArrayList<>(expectedBatchCount);
        for (int start = 0; start < items.size(); start += batchSize) {
            int end = Math.min(start + batchSize, items.size());
            List<T> batch = new ArrayList<>(end - start);
            for (int index = start; index < end; index++) {
                T item = items.get(index);
                if (item == null) {
                    throw new IllegalArgumentException(
                            "items must not contain null (index " + index + ')'
                    );
                }
                batch.add(item);
            }
            result.add(Collections.unmodifiableList(batch));
        }
        return Collections.unmodifiableList(result);
    }
}
