package com.payops.routing.domain;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.zip.CRC32;

/** Places a payment in a percentage split, deterministically per payment key. */
public final class WeightedSplit {

    private WeightedSplit() {
    }

    /** Bucket 0..99 of a key; a missing key falls in bucket 0. */
    public static int bucket(String key) {
        if (key == null || key.isEmpty()) {
            return 0;
        }
        CRC32 crc = new CRC32();
        crc.update(key.getBytes(StandardCharsets.UTF_8));
        return (int) (crc.getValue() % 100);
    }

    /** Index of the target whose cumulative weight range contains the bucket. */
    public static int pick(List<RoutingTarget> targets, int bucket) {
        int cumulative = 0;
        for (int i = 0; i < targets.size(); i++) {
            cumulative += targets.get(i).weight();
            if (bucket < cumulative) {
                return i;
            }
        }
        return targets.size() - 1;
    }
}
