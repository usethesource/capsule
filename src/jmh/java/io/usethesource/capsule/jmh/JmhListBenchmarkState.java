/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh;

import io.usethesource.capsule.jmh.api.JmhList;
import io.usethesource.capsule.jmh.api.JmhValue;
import io.usethesource.capsule.jmh.api.JmhValueFactory;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import java.util.function.BiPredicate;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Timeout;
import org.openjdk.jmh.annotations.Warmup;

@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
@State(Scope.Thread)
@Fork(2)
@Warmup(iterations = 1, time = 1, timeUnit = TimeUnit.SECONDS)
@Measurement(iterations = 3, time = 1, timeUnit = TimeUnit.SECONDS)
@Timeout(time = 30, timeUnit = TimeUnit.SECONDS)
public abstract class JmhListBenchmarkState {

  @Param({"LIST"})
  public BenchmarkUtils.DataType dataType;

  @Param({"MATCH"})
  public BenchmarkUtils.SampleDataSelection sampleDataSelection;

  @Param({"PUSH_BACK"})
  public BenchmarkUtils.ListConstruction construction;

  /*
   * (for (i <- 0 to 23) yield s"'${Math.pow(2, i).toInt}'").mkString(", ").replace("'", "\"")
   */
  @Param({
    "1", "2", "4", "8", "16", "32", "64", "128", "256", "512", "1024", "2048", "4096", "8192",
    "16384", "32768", "65536", "131072", "262144", "524288", "1048576", "2097152", "4194304",
    "8388608"
  })
  protected int size;

  @Param({"0"}) // "1", "2", "3", "4", "5", "6", "7", "8", "9"
  protected int run;

  // Use -p producer=SLEEPING_INTEGER to diagnose the number of equality and hash calls.
  @Param({"PDB_INTEGER", "PURE_INTEGER", "COUNTING_INTEGER"})
  public ElementProducer producer;

  public JmhValueFactory valueFactory;

  public JmhList testList;
  public JmhList testListRealDuplicate;
  protected JmhList emptyList;

  public static final int CACHED_NUMBERS_SIZE = 8;
  public static final int UPDATE_CHAIN_LENGTH = 32;
  private static final int CONCATENATE_CHUNK_LENGTH = 3000;
  private static final int SPLICE_CHUNK_LENGTH = 40;
  public JmhValue[] cachedNumbers = new JmhValue[CACHED_NUMBERS_SIZE];

  /**
   * Random indices into the test list if it is not empty, used by {@code timeHotRandomGet}, {@code
   * timeHotDependentRandomGet}, {@code timeUpdate} and {@code timeEqualsDeltaDuplicate}.
   */
  public int[] cachedIndices = new int[CACHED_NUMBERS_SIZE];

  /**
   * One distinct element per step of {@code timeSequentialUpdateChain}. On a list shorter than the
   * chain, the chain visits a slot more than once. Capsule's {@code update} returns the vector
   * itself when the slot already holds the element.
   */
  protected final JmhValue[] updateChainNumbers = new JmhValue[UPDATE_CHAIN_LENGTH];

  protected void prepareLists(BenchmarkUtils.ValueFactoryFactory factory) {
    valueFactory = factory.getInstance();
    final int[] data = BenchmarkUtils.generateTestData(size, run);
    setUpTestLists(data);

    final Random indexRng = new Random(0xCAFEBABEL ^ size);
    final Random sampleRng = new Random(2147483647L);
    for (int i = 0; i < CACHED_NUMBERS_SIZE; i++) {
      cachedIndices[i] = size == 0 ? 0 : indexRng.nextInt(size);
      if (sampleDataSelection == BenchmarkUtils.SampleDataSelection.MATCH && size > 0) {
        cachedNumbers[i] =
            i < size ? producer.createFromInt(data[size - 1 - i]) : cachedNumbers[i % size];
      } else {
        cachedNumbers[i] = producer.createFromInt(sampleRng.nextInt());
      }
    }
    for (int i = 0; i < UPDATE_CHAIN_LENGTH; i++) {
      updateChainNumbers[i] = producer.createFromInt(sampleRng.nextInt());
    }
  }

  protected static void requireDerivedFrom(
      final String fixture, final JmhList source, final JmhList derived) {
    if (derived.unwrap() == source.unwrap()) {
      throw new IllegalStateException(fixture + ": the result is the source list itself");
    }
    requireElements(fixture, source, derived, (expected, actual) -> expected == actual);
  }

  private static void requireElements(
      final String fixture,
      final Iterable<JmhValue> expected,
      final JmhList actual,
      final BiPredicate<JmhValue, JmhValue> same) {
    final Iterator<JmhValue> expectedElements = expected.iterator();
    final Iterator<JmhValue> actualElements = actual.iterator();
    int index = 0;
    while (expectedElements.hasNext() && actualElements.hasNext()) {
      if (!same.test(expectedElements.next(), actualElements.next())) {
        throw new IllegalStateException(fixture + ": element " + index + " differs");
      }
      index++;
    }
    if (expectedElements.hasNext() || actualElements.hasNext() || actual.size() != index) {
      throw new IllegalStateException(fixture + ": length differs at index " + index);
    }
  }

  private static int[] shuffledPositions(final int size, final Random rand) {
    final int[] positions = new int[size];
    for (int i = 0; i < size; i++) {
      positions[i] = i;
    }
    for (int i = size - 1; i > 0; i--) {
      final int j = rand.nextInt(i + 1);
      final int position = positions[i];
      positions[i] = positions[j];
      positions[j] = position;
    }
    return positions;
  }

  // A Fenwick tree stores the current length of each segment in the final order.
  private static int lengthBefore(int[] tree, int segment) {
    int length = 0;
    for (int i = segment; i > 0; i -= i & -i) {
      length += tree[i];
    }
    return length;
  }

  private static void addLength(int[] tree, int segment, int delta) {
    for (int i = segment + 1; i < tree.length; i += i & -i) {
      tree[i] += delta;
    }
  }

  private static int[] insertionIndices(final int[] positions) {
    final int[] fenwickTree = new int[positions.length + 1];
    final int[] indices = new int[positions.length];
    for (int k = 0; k < positions.length; k++) {
      indices[k] = lengthBefore(fenwickTree, positions[k]);
      addLength(fenwickTree, positions[k], 1);
    }
    return indices;
  }

  protected static JmhList createList(
      final JmhValueFactory valueFactory,
      final ElementProducer producer,
      final int[] data,
      final int run,
      final BenchmarkUtils.ListConstruction construction) {
    final int size = data.length;

    switch (construction) {
      case PUSH_BACK:
        {
          final JmhList.Builder builder = valueFactory.listBuilder();

          for (int i = size - 1; i >= 0; i--) {
            builder.pushBack(producer.createFromInt(data[i]));
          }

          return builder.done();
        }

      case CONCATENATE:
        {
          final Random rand = new Random(BenchmarkUtils.seedFromSizeAndRun(size, run) + 53);
          JmhList list = valueFactory.listBuilder().done();

          int start = 0;
          while (start < size) {
            final int end = Math.min(size, start + 1 + rand.nextInt(CONCATENATE_CHUNK_LENGTH));
            final JmhList.Builder chunk = valueFactory.listBuilder();
            for (int i = start; i < end; i++) {
              chunk.pushBack(producer.createFromInt(data[size - 1 - i]));
            }
            list = list.concatenate(chunk.done());
            start = end;
          }

          return list;
        }

      case PUSH_FRONT:
        {
          JmhList list = valueFactory.listBuilder().done();

          for (int i = 0; i < size; i++) {
            list = list.pushFront(producer.createFromInt(data[i]));
          }

          return list;
        }

      case RANDOM_INSERT:
        {
          final Random rand = new Random(BenchmarkUtils.seedFromSizeAndRun(size, run) + 47);
          final int[] positions = shuffledPositions(size, rand);
          final int[] indices = insertionIndices(positions);
          JmhList list = valueFactory.listBuilder().done();

          for (int k = 0; k < size; k++) {
            list = list.insertAt(indices[k], producer.createFromInt(data[size - 1 - positions[k]]));
          }

          return list;
        }

      case SPLICE:
        return splice(valueFactory, producer, data, run);

      default:
        throw new IllegalStateException("Unsupported list construction: " + construction);
    }
  }

  /**
   * Builds the list from {@code data.length} filler elements by splices of chunks of 1 to {@value
   * #SPLICE_CHUNK_LENGTH} elements. In random order, it inserts each chunk of the result and
   * deletes each chunk of filler with {@code take}, {@code concatenate} and {@code drop}. Every
   * element of the result arrives by a splice, and the size stays near {@code data.length}.
   */
  private static JmhList splice(
      final JmhValueFactory valueFactory,
      final ElementProducer producer,
      final int[] data,
      final int run) {
    final int size = data.length;
    final Random rand = new Random(BenchmarkUtils.seedFromSizeAndRun(size, run) + 59);

    int[] lengths = new int[16];
    int[] dataStarts = new int[16];
    int count = 0;
    int dataLeft = size;
    int fillerLeft = size;
    while (dataLeft + fillerLeft > 0) {
      final boolean filler = rand.nextInt(dataLeft + fillerLeft) >= dataLeft;
      final int length =
          Math.min(filler ? fillerLeft : dataLeft, 1 + rand.nextInt(SPLICE_CHUNK_LENGTH));
      if (count == lengths.length) {
        lengths = Arrays.copyOf(lengths, 2 * count);
        dataStarts = Arrays.copyOf(dataStarts, 2 * count);
      }
      lengths[count] = length;
      dataStarts[count] = filler ? -1 : size - dataLeft;
      if (filler) {
        fillerLeft -= length;
      } else {
        dataLeft -= length;
      }
      count++;
    }

    final int[] fenwickTree = new int[count + 1];
    for (int i = 1; i <= count; i++) {
      if (dataStarts[i - 1] < 0) {
        fenwickTree[i] += lengths[i - 1];
      }
      final int parent = i + (i & -i);
      if (parent <= count) {
        fenwickTree[parent] += fenwickTree[i];
      }
    }

    final int[] order = shuffledPositions(count, rand);

    final JmhValue fillerValue = producer.createFromInt(0);
    final JmhList.Builder fillerBuilder = valueFactory.listBuilder();
    for (int i = 0; i < size; i++) {
      fillerBuilder.pushBack(fillerValue);
    }
    JmhList list = fillerBuilder.done();

    for (final int segment : order) {
      final int position = lengthBefore(fenwickTree, segment);
      final int length = lengths[segment];
      final int delta;
      if (dataStarts[segment] < 0) {
        list = list.take(position).concatenate(list.drop(position + length));
        delta = -length;
      } else {
        final JmhList.Builder piece = valueFactory.listBuilder();
        for (int i = dataStarts[segment]; i < dataStarts[segment] + length; i++) {
          piece.pushBack(producer.createFromInt(data[size - 1 - i]));
        }
        list = list.take(position).concatenate(piece.done()).concatenate(list.drop(position));
        delta = length;
      }
      addLength(fenwickTree, segment, delta);
    }

    return list;
  }

  private void setUpTestLists(int[] data) {
    emptyList = valueFactory.listBuilder().done();
    testList = createList(valueFactory, producer, data, run, construction);
    testListRealDuplicate = createList(valueFactory, producer, data, run, construction);

    if (construction != BenchmarkUtils.ListConstruction.PUSH_BACK) {
      final List<JmhValue> expected = new ArrayList<>(size);
      for (int i = size - 1; i >= 0; i--) {
        expected.add(producer.createFromInt(data[i]));
      }
      requireElements(construction.name(), expected, testList, Objects::equals);
      requireElements(
          construction.name() + ", duplicate", expected, testListRealDuplicate, Objects::equals);
    }
  }
}
