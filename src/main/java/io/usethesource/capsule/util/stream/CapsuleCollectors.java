/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.util.stream;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collector;

import io.usethesource.capsule.SetMultimap;
import io.usethesource.capsule.annotation.Experimental;

public class CapsuleCollectors {

  public static final Set<Collector.Characteristics> UNORDERED =
      Collections.unmodifiableSet(EnumSet.of(Collector.Characteristics.UNORDERED));

  public static <T> Collector<T, ?, io.usethesource.capsule.Set.Immutable<T>> toSet() {
    return new DefaultCollector<>(
        (Supplier<io.usethesource.capsule.Set.Transient<T>>) io.usethesource.capsule.Set.Transient::of,
        io.usethesource.capsule.Set.Transient::__insert, (left, right) -> {
      left.__insertAll(right);
      return left;
    }, io.usethesource.capsule.Set.Transient::freeze, UNORDERED);
  }

//  public static <T, K, V> Collector<T, ?, io.usethesource.capsule.Map.Immutable<K, V>> toMap(
//      Function<? super T, ? extends K> keyMapper, Function<? super T, ? extends V> valueMapper) {
//
//    /** extract key/value from type {@code T} and insert into multimap */
//    final BiConsumer<io.usethesource.capsule.Map.Transient<K, V>, T> accumulator =
//        (map, element) -> map.__put(keyMapper.apply(element), valueMapper.apply(element));
//
//    return new DefaultCollector<>(
//        io.usethesource.capsule.Map::of,
//        accumulator,
//        (left, right) -> {
//          left.union(right);
//          return left;
//        }, io.usethesource.capsule.Map.Transient::freeze, UNORDERED);
//  }

  public static <T, K, V> Collector<T, ?, SetMultimap.Immutable<K, V>> toSetMultimap(
      Function<? super T, ? extends K> keyMapper, Function<? super T, ? extends V> valueMapper) {

    /** extract key/value from type {@code T} and insert into multimap */
    final BiConsumer<SetMultimap.Transient<K, V>, T> accumulator =
        (map, element) -> map.__insert(keyMapper.apply(element), valueMapper.apply(element));

    return new DefaultCollector<>(
        SetMultimap.Transient::of,
        accumulator,
        (left, right) -> {
          left.union(right);
          return left;
        }, SetMultimap.Transient::freeze, UNORDERED);
  }

  /**
   * Returns a collector that gathers the elements into a {@link io.usethesource.capsule.Vector}
   * in encounter order. Partial results of a parallel stream are concatenated.
   */
  @Experimental
  public static <T> Collector<T, ?, io.usethesource.capsule.Vector.Immutable<T>> toVector() {
    return new DefaultCollector<T, VectorBuffer<T>, io.usethesource.capsule.Vector.Immutable<T>>(
        VectorBuffer::new,
        VectorBuffer::add,
        VectorBuffer::combine,
        VectorBuffer::build,
        Collections.emptySet());
  }

  // Buffers elements instead of holding a Vector.Transient: a builder is confined to the thread
  // that created it, and a collector's container can move between threads. build() creates and
  // freezes its builder within one call.
  private static final class VectorBuffer<T> {
    private io.usethesource.capsule.Vector.Immutable<T> built =
        io.usethesource.capsule.Vector.Immutable.of();
    private List<T> pending = new ArrayList<>();

    void add(T item) {
      pending.add(item);
    }

    io.usethesource.capsule.Vector.Immutable<T> build() {
      if (!pending.isEmpty()) {
        final io.usethesource.capsule.Vector.Transient<T> builder =
            io.usethesource.capsule.Vector.Transient.of();
        for (T item : pending) {
          builder.pushBack(item);
        }
        built = built.concatenate(builder.freeze());
        pending = new ArrayList<>();
      }
      return built;
    }

    VectorBuffer<T> combine(VectorBuffer<T> right) {
      built = build().concatenate(right.build());
      return this;
    }
  }

}
