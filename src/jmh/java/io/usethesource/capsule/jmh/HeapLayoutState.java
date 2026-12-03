/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh;

import com.sun.management.HotSpotDiagnosticMXBean;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.infra.IterationParams;
import org.openjdk.jmh.runner.IterationType;

/**
 * Puts the fixture of a benchmark into the heap layout that {@code heapLayout} names, and counts
 * the collections of setup, warm-up and measurement. The trial setup of the benchmark takes this
 * state as an argument and calls {@link #finishSetup()} as its last statement.
 *
 * <p>{@code AS_BUILT} keeps the layout that the setup leaves. A young collection during the setup
 * can move part of the fixture. {@code COMPACTED} ends the setup with {@code System.gc()}, because
 * the read speed of an as-built fixture depends on how the setup allocated it. Use it with G1,
 * Parallel or Serial, whose {@code System.gc()} runs a full collection that compacts the heap.
 *
 * <p>The trial teardown prints the counts of each collector per phase. JMH prints the score of the
 * last measurement iteration on the line after the counts.
 */
@State(Scope.Thread)
public class HeapLayoutState {

  public enum HeapLayout {
    AS_BUILT,
    COMPACTED
  }

  @Param({"COMPACTED"})
  public HeapLayout heapLayout;

  private final List<GarbageCollectorMXBean> collectors =
      ManagementFactory.getGarbageCollectorMXBeans();
  private final long[] phaseStart = new long[collectors.size()];
  private final long[] setupCounts = new long[collectors.size()];
  private final long[] warmupCounts = new long[collectors.size()];
  private final long[] measurementCounts = new long[collectors.size()];
  private boolean setupFinished;

  @Setup(Level.Trial)
  public void startSetup() {
    readCounts(phaseStart);
  }

  public void finishSetup() {
    if (heapLayout == HeapLayout.COMPACTED) {
      compact();
    }
    addCountsSincePhaseStart(setupCounts);
    setupFinished = true;
  }

  private void compact() {
    if (explicitGcRunsConcurrently()) {
      throw new IllegalStateException(
          "heapLayout=COMPACTED: ExplicitGCInvokesConcurrent is on, so"
              + " System.gc() runs a concurrent cycle that does not compact the fixture");
    }
    final long before = totalCount();
    System.gc();
    if (totalCount() == before) {
      throw new IllegalStateException(
          "heapLayout=COMPACTED: System.gc() ran no collection, so the fixture is not compacted");
    }
  }

  private static boolean explicitGcRunsConcurrently() {
    final HotSpotDiagnosticMXBean hotSpot =
        ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
    return hotSpot != null
        && Boolean.parseBoolean(hotSpot.getVMOption("ExplicitGCInvokesConcurrent").getValue());
  }

  @Setup(Level.Iteration)
  public void startIteration() {
    if (!setupFinished) {
      throw new IllegalStateException(
          "heapLayout=" + heapLayout + ": the benchmark setup did not call finishSetup()");
    }
    readCounts(phaseStart);
  }

  @TearDown(Level.Iteration)
  public void finishIteration(IterationParams iteration) {
    addCountsSincePhaseStart(
        iteration.getType() == IterationType.WARMUP ? warmupCounts : measurementCounts);
  }

  @TearDown(Level.Trial)
  public void printCollectionCounts() {
    System.out.println();
    System.out.println(
        "GC counts ("
            + collectors.stream()
                .map(GarbageCollectorMXBean::getName)
                .collect(Collectors.joining("/"))
            + "), heap layout "
            + heapLayout
            + ": setup "
            + format(setupCounts)
            + ", warm-up "
            + format(warmupCounts)
            + ", measurement "
            + format(measurementCounts));
  }

  private void readCounts(final long[] counts) {
    for (int i = 0; i < counts.length; i++) {
      counts[i] = count(i);
    }
  }

  private void addCountsSincePhaseStart(final long[] phaseCounts) {
    for (int i = 0; i < phaseCounts.length; i++) {
      phaseCounts[i] += count(i) - phaseStart[i];
    }
  }

  private long totalCount() {
    long total = 0;
    for (int i = 0; i < collectors.size(); i++) {
      total += count(i);
    }
    return total;
  }

  private long count(final int collector) {
    return Math.max(0, collectors.get(collector).getCollectionCount());
  }

  private static String format(final long[] counts) {
    return Arrays.stream(counts).mapToObj(Long::toString).collect(Collectors.joining("/"));
  }
}
