/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Map;
import io.usethesource.capsule.Set;
import io.usethesource.capsule.StableHashCode;
import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentTrieMap.TransientTrieMap;
import io.usethesource.capsule.generators.CollidableInteger;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.MonthDay;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.time.Period;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;

public class PersistentTrieMapHashCodeTest {

  private static final int SIZE = 2_000;

  @Rule
  public final Timeout timeout = Timeout.seconds(60);

  private enum Suit {
    CLUBS,
    HEARTS {
      @Override
      public String toString() {
        return "hearts";
      }
    }
  }

  private static final class IdentityHashed {
  }

  private static final class EqualsWithoutHashCode {
    private final int value;

    EqualsWithoutHashCode(int value) {
      this.value = value;
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof EqualsWithoutHashCode
              && ((EqualsWithoutHashCode) other).value == value;
    }
  }

  private static final class Counters {
    long hashCodes;
    long equalities;
  }

  private static final class Mutable {
    int value;
    private final Counters counters;

    Mutable(int value) {
      this(value, new Counters());
    }

    Mutable(int value, Counters counters) {
      this.value = value;
      this.counters = counters;
    }

    @Override
    public boolean equals(Object other) {
      counters.equalities++;
      return other instanceof Mutable && ((Mutable) other).value == value;
    }

    @Override
    public int hashCode() {
      counters.hashCodes++;
      return value;
    }
  }

  private static final class MutableDecimal extends BigDecimal {
    private static final long serialVersionUID = 1L;

    int offset;

    MutableDecimal(int value) {
      super(value);
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof MutableDecimal && super.equals(other)
              && ((MutableDecimal) other).offset == offset;
    }

    @Override
    public int hashCode() {
      return super.hashCode() + offset;
    }
  }

  private static class Marked implements StableHashCode {
    private final int value;
    private final Counters counters;

    Marked(int value, Counters counters) {
      this.value = value;
      this.counters = counters;
    }

    @Override
    public boolean equals(Object other) {
      counters.equalities++;
      return other instanceof Marked && ((Marked) other).value == value;
    }

    @Override
    public int hashCode() {
      counters.hashCodes++;
      return value;
    }
  }

  private static final class MarkedSubclass extends Marked {
    MarkedSubclass(int value, Counters counters) {
      super(value, counters);
    }
  }

  private static final class MutablePayload {
    final IntFunction<Object> create;
    final Consumer<Object> mutate;

    MutablePayload(IntFunction<Object> create, Consumer<Object> mutate) {
      this.create = create;
      this.mutate = mutate;
    }
  }

  private interface Builder {
    Map.Immutable<Object, Object> build(int size, IntFunction<?> value);
  }

  private static Map.Immutable<Object, Object> empty() {
    return PersistentTrieMap.of();
  }

  private static Map.Immutable<Object, Object> byPut(int from, int to, IntFunction<?> value,
          Map.Immutable<Object, Object> map) {
    for (int i = from; i < to; i++) {
      map = map.__put(i, value.apply(i));
    }
    return map;
  }

  private static java.util.Map<String, Builder> builders() {
    final java.util.Map<String, Builder> builders = new LinkedHashMap<>();
    builders.put("__put", (size, value) -> byPut(0, size, value, empty()));
    builders.put("a transient", (size, value) -> {
      final Map.Transient<Object, Object> builder = PersistentTrieMap.transientOf();
      for (int i = 0; i < size; i++) {
        builder.__put(i, value.apply(i));
      }
      return builder.freeze();
    });
    builders.put("__put and then a transient", (size, value) -> {
      final Map.Transient<Object, Object> builder =
              byPut(0, size / 2, value, empty()).asTransient();
      for (int i = size / 2; i < size; i++) {
        builder.__put(i, value.apply(i));
      }
      return builder.freeze();
    });
    builders.put("__putAll", (size, value) -> {
      final java.util.Map<Object, Object> entries = new LinkedHashMap<>();
      for (int i = 0; i < size; i++) {
        entries.put(i, value.apply(i));
      }
      return empty().__putAll(entries);
    });
    return builders;
  }

  private static boolean caches(java.util.Map<?, ?> map) {
    return map instanceof PersistentTrieMap ? ((PersistentTrieMap<?, ?>) map).hasCachedHashCode()
            : ((TransientTrieMap<?, ?>) map).hasCachedHashCode();
  }

  private static int expectedHashCode(java.util.Map<?, ?> map) {
    return new HashMap<>(map).hashCode();
  }

  private static java.util.Map<String, IntFunction<?>> stablePayloads() {
    final java.util.Map<String, IntFunction<?>> payloads = new LinkedHashMap<>();
    payloads.put("Object", i -> new Object());
    payloads.put("a class without its own hashCode", i -> new IdentityHashed());
    payloads.put("int[]", i -> new int[]{i});
    payloads.put("enum constants", i -> Suit.values()[Math.floorMod(i, 2)]);
    payloads.put("String", i -> "s" + i);
    payloads.put("Boolean", i -> i % 2 == 0);
    payloads.put("Character", i -> (char) i);
    payloads.put("Byte", i -> (byte) i);
    payloads.put("Short", i -> (short) i);
    payloads.put("Integer", i -> i);
    payloads.put("Long", i -> (long) i);
    payloads.put("Float", i -> (float) i);
    payloads.put("Double", i -> (double) i);
    payloads.put("BigInteger", i -> BigInteger.valueOf(i));
    payloads.put("BigDecimal", i -> BigDecimal.valueOf(i));
    payloads.put("UUID", i -> new UUID(i, i));
    payloads.put("Instant", i -> Instant.ofEpochSecond(i));
    payloads.put("Duration", i -> Duration.ofSeconds(i));
    payloads.put("Period", i -> Period.ofDays(i));
    payloads.put("LocalDate", i -> LocalDate.ofEpochDay(i));
    payloads.put("LocalTime", i -> LocalTime.ofSecondOfDay(Math.floorMod(i, 86_400)));
    payloads.put("LocalDateTime", i -> LocalDateTime.ofEpochSecond(i, 0, ZoneOffset.UTC));
    payloads.put("OffsetTime",
            i -> OffsetTime.of(LocalTime.ofSecondOfDay(Math.floorMod(i, 86_400)), ZoneOffset.UTC));
    payloads.put("OffsetDateTime",
            i -> OffsetDateTime.ofInstant(Instant.ofEpochSecond(i), ZoneOffset.UTC));
    payloads.put("ZonedDateTime",
            i -> ZonedDateTime.ofInstant(Instant.ofEpochSecond(i), ZoneId.of("Europe/Amsterdam")));
    payloads.put("ZoneOffset", i -> ZoneOffset.ofTotalSeconds(Math.floorMod(i, 64_800)));
    payloads.put("Year", i -> Year.of(2000 + i));
    payloads.put("YearMonth", i -> YearMonth.of(2000 + i, 1 + Math.floorMod(i, 12)));
    payloads.put("MonthDay", i -> MonthDay.of(1 + Math.floorMod(i, 12), 1 + Math.floorMod(i, 28)));
    payloads.put("PersistentTrieSet", i -> PersistentTrieSet.of(i));
    payloads.put("maps of Integer", i -> PersistentTrieMap.of(i, i));
    payloads.put("a class that implements StableHashCode", i -> new Marked(i, new Counters()));
    payloads.put("a subclass of a class that implements StableHashCode",
            i -> new MarkedSubclass(i, new Counters()));
    payloads.put("vectors of Integer", i -> Vector.Immutable.of(i).pushBack(i));
    payloads.put("vectors of maps of Integer",
            i -> Vector.Immutable.of(PersistentTrieMap.of(i, i)));
    payloads.put("mixed stable classes", i -> {
      switch (Math.floorMod(i, 5)) {
        case 0:
          return i;
        case 1:
          return "s" + i;
        case 2:
          return Suit.CLUBS;
        case 3:
          return Vector.Immutable.of(i);
        default:
          return new IdentityHashed();
      }
    });
    return payloads;
  }

  private static java.util.Map<String, IntFunction<?>> unstablePayloads() {
    final java.util.Map<String, IntFunction<?>> payloads = new LinkedHashMap<>();
    payloads.put("ArrayList", i -> new ArrayList<>(List.of(i)));
    payloads.put("a mutable class with its own hashCode", Mutable::new);
    payloads.put("a subclass of BigDecimal", MutableDecimal::new);
    payloads.put("a class that overrides equals but not hashCode", EqualsWithoutHashCode::new);
    payloads.put("Optional", Optional::of);
    payloads.put("Set.Transient", i -> PersistentTrieSet.transientOf(i));
    payloads.put("Map.Transient", i -> PersistentTrieMap.transientOf(i, i));
    payloads.put("SetMultimap.Immutable", i -> PersistentTrieSetMultimap.of(i, i));
    payloads.put("BinaryRelation.Immutable",
            i -> PersistentBidirectionalTrieSetMultimap.of().__insert(i, i));
    payloads.put("Vector.Transient", i -> {
      final Vector.Transient<Integer> builder = Vector.Transient.of();
      builder.pushBack(i);
      return builder;
    });
    payloads.put("vectors of ArrayList", i -> Vector.Immutable.of(new ArrayList<>(List.of(i))));
    payloads.put("maps with a mutable value", i -> PersistentTrieMap.of(i, new Mutable(i)));
    payloads.put("one ArrayList among Integer values",
            i -> i == SIZE / 2 ? new ArrayList<>(List.of(i)) : i);
    return payloads;
  }

  @Test
  public void mapsOfValuesWithStableHashCodesCacheTheirHashCode() {
    for (java.util.Map.Entry<String, IntFunction<?>> payload : stablePayloads().entrySet()) {
      for (java.util.Map.Entry<String, Builder> builder : builders().entrySet()) {
        final String name = payload.getKey() + " built by " + builder.getKey();
        final Map.Immutable<Object, Object> map =
                builder.getValue().build(SIZE, payload.getValue());
        assertEquals(name, SIZE, map.size());
        assertTrue("caches the hash code of a map of " + name, caches(map));
        assertEquals(name, expectedHashCode(map), map.hashCode());
        final Map.Transient<Object, Object> reopened = map.asTransient();
        assertTrue("caches the hash code of a transient of a map of " + name, caches(reopened));
        assertEquals(name, map.hashCode(), reopened.hashCode());
      }
    }
  }

  @Test
  public void mapsOfValuesWithoutStableHashCodesDoNotCacheTheirHashCode() {
    for (java.util.Map.Entry<String, IntFunction<?>> payload : unstablePayloads().entrySet()) {
      for (java.util.Map.Entry<String, Builder> builder : builders().entrySet()) {
        final String name = payload.getKey() + " built by " + builder.getKey();
        final Map.Immutable<Object, Object> map =
                builder.getValue().build(SIZE, payload.getValue());
        assertEquals(name, SIZE, map.size());
        assertFalse("does not cache the hash code of a map of " + name, caches(map));
        assertEquals(name, expectedHashCode(map), map.hashCode());
        final Map.Transient<Object, Object> reopened = map.asTransient();
        assertFalse("does not cache the hash code of a transient of a map of " + name,
                caches(reopened));
        assertEquals(name, expectedHashCode(map), reopened.hashCode());
      }
    }
  }

  @Test
  public void hashCodeReflectsMutatedValues() {
    final java.util.Map<String, MutablePayload> payloads = new LinkedHashMap<>();
    payloads.put("ArrayList", new MutablePayload(i -> new ArrayList<>(List.of(i)),
            e -> ((List<Object>) e).add(7)));
    payloads.put("a mutable class with its own hashCode",
            new MutablePayload(Mutable::new, e -> ((Mutable) e).value += 1_000_000));
    payloads.put("a subclass of BigDecimal",
            new MutablePayload(MutableDecimal::new, e -> ((MutableDecimal) e).offset++));
    payloads.put("Set.Transient", new MutablePayload(i -> PersistentTrieSet.transientOf(i),
            e -> ((Set.Transient<Object>) e).__insert(-1_000_000)));
    payloads.put("vectors of a mutable class", new MutablePayload(
            i -> Vector.Immutable.of(new Mutable(i)),
            e -> ((Mutable) ((Vector<?>) e).get(0)).value += 1_000_000));
    payloads.put("maps with a mutable value", new MutablePayload(
            i -> PersistentTrieMap.of(i, new Mutable(i)),
            e -> ((Mutable) ((java.util.Map<?, ?>) e).values().iterator().next()).value
                    += 1_000_000));
    for (java.util.Map.Entry<String, MutablePayload> payload : payloads.entrySet()) {
      for (java.util.Map.Entry<String, Builder> builder : builders().entrySet()) {
        final Map.Immutable<Object, Object> map =
                builder.getValue().build(SIZE, payload.getValue().create);
        final Map.Transient<Object, Object> reopened = map.asTransient();
        for (int key : new int[]{0, SIZE / 2, SIZE - 1}) {
          final String name =
                  payload.getKey() + " built by " + builder.getKey() + ", mutated at " + key;
          final int before = map.hashCode();
          payload.getValue().mutate.accept(map.get(key));
          assertNotEquals(name, before, expectedHashCode(map));
          assertEquals(name, expectedHashCode(map), map.hashCode());
          assertEquals(name + ", in a transient", expectedHashCode(map), reopened.hashCode());
        }
      }
    }
  }

  private static java.util.Map<Object, Object> mutables(int from, int to, Counters counters) {
    final java.util.Map<Object, Object> entries = new LinkedHashMap<>();
    for (int i = from; i < to; i++) {
      entries.put(i, new Mutable(i, counters));
    }
    return entries;
  }

  @Test
  public void editsDoNotHashValuesWithoutStableHashCodes() {
    final Counters counters = new Counters();
    Map.Immutable<Object, Object> map = byPut(0, SIZE, i -> new Mutable(i, counters), empty());
    for (int i = 0; i < SIZE; i += 3) {
      map = map.__put(i, new Mutable(-i, counters));
    }
    for (int i = 0; i < SIZE; i += 5) {
      map = map.__remove(i);
    }
    map = map.__putAll(mutables(SIZE / 2, 2 * SIZE, counters));
    final Map.Transient<Object, Object> builder = map.asTransient();
    for (int i = 0; i < 3 * SIZE; i += 2) {
      builder.__put(i, new Mutable(i + 1, counters));
    }
    for (int i = 0; i < 3 * SIZE; i += 7) {
      builder.__remove(i);
    }
    builder.__putAll(mutables(0, SIZE, counters));
    final Iterator<Object> keys = builder.keyIterator();
    keys.next();
    keys.remove();
    final Map.Immutable<Object, Object> frozen = builder.freeze();
    final Map.Transient<Object, Object> fromEmpty = PersistentTrieMap.transientOf();
    for (int i = 0; i < SIZE; i++) {
      fromEmpty.__put(i, new Mutable(i, counters));
    }
    fromEmpty.__putAll(mutables(SIZE / 2, SIZE + SIZE / 2, counters));
    fromEmpty.freeze();
    assertEquals("value hashCode calls of the edits", 0, counters.hashCodes);
    assertFalse("does not cache the hash code of the frozen map", caches(frozen));
    assertEquals(expectedHashCode(frozen), frozen.hashCode());
    assertTrue("hashCode hashes the values", counters.hashCodes > 0);
  }

  @Test
  public void editsHashEachValueWithAStableHashCodeOnce() {
    final Counters counters = new Counters();
    for (boolean withUnstableValue : new boolean[]{false, true}) {
      final String name = withUnstableValue ? "with an unstable value" : "with stable values";
      Map.Immutable<Object, Object> map = withUnstableValue
              ? empty().__put(-1, new ArrayList<>(List.of(-1))) : empty();
      for (int i = 0; i < SIZE; i++) {
        counters.hashCodes = 0;
        map = map.__put(i, new Marked(i, counters));
        assertEquals("value hashCode calls of an insert " + name, 1, counters.hashCodes);
      }
      for (int i = 0; i < SIZE; i += 7) {
        counters.hashCodes = 0;
        map = map.__put(i,
                i % 2 == 0 ? new Marked(-i, counters) : new MarkedSubclass(-i, counters));
        assertEquals("value hashCode calls of a replace " + name, 2, counters.hashCodes);
      }
      for (int i = 0; i < SIZE; i += 11) {
        counters.hashCodes = 0;
        map = map.__remove(i);
        assertEquals("value hashCode calls of a remove " + name, 1, counters.hashCodes);
      }
      for (int round = 0; round < 2; round++) {
        Map.Immutable<Object, Object> incoming = empty();
        int common = 0;
        for (int i = -SIZE / 2 - round; i < SIZE; i += 3) {
          if (i == -1) {
            continue;
          }
          incoming = incoming.__put(i, new Marked(i + 7, counters));
          if (map.containsKey(i)) {
            common++;
          }
        }
        counters.hashCodes = 0;
        if (round == 0) {
          map = map.__putAll(incoming);
        } else {
          map = map.__mergeAll(incoming, (existing, value) -> new Marked(-7, counters));
        }
        assertEquals("value hashCode calls of a combination with a trie " + name + ", round "
                + round, incoming.size() + common, counters.hashCodes);
      }
      final Map.Transient<Object, Object> builder = map.asTransient();
      for (int i = SIZE; i < 2 * SIZE; i++) {
        counters.hashCodes = 0;
        builder.__put(i, new Marked(i, counters));
        assertEquals("value hashCode calls of a transient insert " + name, 1, counters.hashCodes);
      }
      for (int i = 2; i < 2 * SIZE; i += 11) {
        counters.hashCodes = 0;
        builder.__put(i, i % 3 == 0 ? new MarkedSubclass(-i, counters) : new Marked(-i, counters));
        assertEquals("value hashCode calls of a transient replace " + name, 2,
                counters.hashCodes);
      }
      for (int i = 1; i < 2 * SIZE; i += 11) {
        counters.hashCodes = 0;
        builder.__remove(i);
        assertEquals("value hashCode calls of a transient remove " + name, 1, counters.hashCodes);
      }
      counters.hashCodes = 0;
      final Map.Immutable<Object, Object> frozen = builder.freeze();
      assertEquals("value hashCode calls of freeze " + name, 0, counters.hashCodes);
      assertEquals(name, !withUnstableValue, caches(frozen));
      if (!withUnstableValue) {
        assertEquals(expectedHashCode(frozen), frozen.hashCode());
        counters.hashCodes = 0;
        frozen.hashCode();
        builder.hashCode();
        assertEquals("value hashCode calls of hashCode " + name, 0, counters.hashCodes);
      }
    }
  }

  @Test
  public void mapsCacheAgainOnceTheirLastUnstableValueLeaves() {
    final Object[][] edits = {
        {5, new ArrayList<>(List.of(1)), false},
        {SIZE, new Mutable(1), false},
        {SIZE + 1, new ArrayList<>(List.of(2)), false},
        {5, new Mutable(3), false},
        {SIZE + 1, null, false},
        {5, 5, false},
        {SIZE, "s", true}};
    for (boolean viaTransient : new boolean[]{false, true}) {
      final String name = viaTransient ? "a transient" : "a persistent map";
      Map.Immutable<Object, Object> map = byPut(0, SIZE, i -> i, empty());
      final Map.Transient<Object, Object> builder = map.asTransient();
      for (int step = 0; step < edits.length; step++) {
        final Object key = edits[step][0];
        final Object value = edits[step][1];
        if (viaTransient && value == null) {
          builder.__remove(key);
        } else if (viaTransient) {
          builder.__put(key, value);
        } else {
          map = value == null ? map.__remove(key) : map.__put(key, value);
        }
        final java.util.Map<Object, Object> edited = viaTransient ? builder : map;
        assertEquals(name + " after edit " + step, edits[step][2], caches(edited));
        assertEquals(name + " after edit " + step, expectedHashCode(edited), edited.hashCode());
      }
      final Map.Immutable<Object, Object> result = viaTransient ? builder.freeze() : map;
      assertTrue(name, caches(result));
      assertEquals(name, byPut(0, SIZE, i -> i, empty()).__put(SIZE, "s"), result);
    }
  }

  @Test
  public void equalsRejectsOnTheHashCodeOnlyWhenBothMapsCacheIt() {
    final Counters counters = new Counters();
    final Map.Immutable<Object, Object> map = byPut(0, SIZE, i -> new Marked(i, counters), empty());
    for (int differing : new int[]{0, SIZE / 2, SIZE - 1}) {
      final Map.Immutable<Object, Object> other =
              byPut(0, SIZE, i -> new Marked(i == differing ? -1_000 : i, counters), empty());
      counters.equalities = 0;
      assertFalse(map.equals(other));
      assertFalse(map.asTransient().equals(other.asTransient()));
      assertEquals("value equals calls for maps that differ at " + differing, 0,
              counters.equalities);
      final Map.Immutable<Object, Object> unstable = map.__put(SIZE, new ArrayList<>());
      final Map.Immutable<Object, Object> otherUnstable = other.__put(SIZE, new ArrayList<>());
      counters.equalities = 0;
      assertFalse(unstable.equals(otherUnstable));
      assertFalse(unstable.asTransient().equals(otherUnstable.asTransient()));
      assertTrue("value equals calls for maps with unstable values that differ at " + differing,
              counters.equalities > 0);
    }

    final Mutable shared = new Mutable(1);
    final Map.Immutable<Object, Object> before = empty().__put("k", shared).__put("j", 2);
    shared.value = 2;
    final Map.Immutable<Object, Object> after = empty().__put("k", shared).__put("j", 2);
    assertTrue("maps with a shared value that changed between their builds", before.equals(after));
    assertTrue("maps with a shared value that changed between their builds, reversed",
            after.equals(before));
    assertTrue("transients with a shared value that changed between their builds",
            before.asTransient().equals(after.asTransient()));
    assertEquals(before.hashCode(), after.hashCode());

    final Map.Immutable<Object, Object> ofVector =
            empty().__put(1, Vector.Immutable.of(1).pushBack(2)).__put(2, 2);
    final Map.Immutable<Object, Object> ofArrayList =
            empty().__put(1, new ArrayList<>(List.of(1, 2))).__put(2, 2);
    assertTrue("caches the hash code of a map of a vector", caches(ofVector));
    assertFalse("does not cache the hash code of a map of an ArrayList", caches(ofArrayList));
    assertTrue("a map of a vector equals a map of an equal ArrayList",
            ofVector.equals(ofArrayList));
    assertTrue("a map of an ArrayList equals a map of an equal vector",
            ofArrayList.equals(ofVector));
    assertTrue("a transient of a vector equals a transient of an equal ArrayList",
            ofVector.asTransient().equals(ofArrayList.asTransient()));
    assertTrue("a transient of an ArrayList equals a transient of an equal vector",
            ofArrayList.asTransient().equals(ofVector.asTransient()));

    final Map.Immutable<Object, Object> swapped = empty().__put(0, 1).__put(1, 0);
    final Map.Immutable<Object, Object> shifted = empty().__put(2, 3).__put(3, 2);
    assertEquals(swapped.hashCode(), shifted.hashCode());
    assertTrue("both maps cache their hash codes", caches(swapped) && caches(shifted));
    assertFalse("maps with equal cached hash codes and other entries", swapped.equals(shifted));
    assertFalse("transients with equal cached hash codes and other entries",
            swapped.asTransient().equals(shifted.asTransient()));
  }

  @Test
  public void mapsAndVectorsOfMapsCacheOnlyWhenTheInnerMapsCache() {
    final Map.Immutable<Object, Object> stableInner = byPut(0, 100, i -> i, empty());
    final Mutable mutable = new Mutable(1);
    final Map.Immutable<Object, Object> unstableInner = stableInner.__put(100, mutable);

    final Map.Immutable<Object, Object> stableOuter = empty().__put("a", stableInner).__put("b", 1);
    assertTrue("caches the hash code of a map of a caching map", caches(stableOuter));
    assertEquals(expectedHashCode(stableOuter), stableOuter.hashCode());
    final Map.Immutable<Object, Object> unstableOuter =
            empty().__put("a", unstableInner).__put("b", 1);
    assertFalse("does not cache the hash code of a map of a non-caching map",
            caches(unstableOuter));

    final Vector.Immutable<Object> stableVector =
            Vector.Immutable.<Object>of(stableInner).pushBack(1);
    final Vector.Immutable<Object> unstableVector =
            Vector.Immutable.<Object>of(unstableInner).pushBack(1);
    stableVector.hashCode();
    unstableVector.hashCode();
    assertTrue("caches the hash code of a vector of a caching map",
            ((PersistentRelaxedVector<?>) stableVector).hasCachedHashCode());
    assertFalse("does not cache the hash code of a vector of a non-caching map",
            ((PersistentRelaxedVector<?>) unstableVector).hasCachedHashCode());
    final Map.Immutable<Object, Object> ofVectors =
            empty().__put(1, stableVector).__put(2, unstableVector);
    assertFalse("does not cache the hash code of a map of vectors of maps", caches(ofVectors));
    assertTrue("caches the hash code once the vector of a non-caching map leaves",
            caches(ofVectors.__remove(2)));

    final int outerBefore = unstableOuter.hashCode();
    final int vectorBefore = unstableVector.hashCode();
    final int mapOfVectorsBefore = ofVectors.hashCode();
    mutable.value += 1_000_000;
    assertNotEquals(outerBefore, unstableOuter.hashCode());
    assertEquals(expectedHashCode(unstableOuter), unstableOuter.hashCode());
    assertNotEquals(vectorBefore, unstableVector.hashCode());
    assertEquals(new ArrayList<>(unstableVector).hashCode(), unstableVector.hashCode());
    assertNotEquals(mapOfVectorsBefore, ofVectors.hashCode());
    assertEquals(expectedHashCode(ofVectors), ofVectors.hashCode());
  }

  @Test
  public void vectorAndMapValuesAreDecidedPerInstance() {
    final Vector.Immutable<Object> stableVector = Vector.Immutable.of(1);
    final Vector.Immutable<Object> unstableVector = Vector.Immutable.of(new Mutable(2));
    final Map.Immutable<Object, Object> stableMap = PersistentTrieMap.of(1, 1);
    final Map.Immutable<Object, Object> unstableMap = PersistentTrieMap.of(1, new Mutable(2));
    final List<Object[]> pairs = List.of(new Object[]{stableVector, unstableVector},
            new Object[]{stableMap, unstableMap});
    for (Object[] pair : pairs) {
      final String name = pair[0].getClass().getSimpleName();
      final Map.Transient<Object, Object> inserted = PersistentTrieMap.transientOf();
      inserted.__put(1, pair[0]);
      assertTrue(name, caches(inserted));
      inserted.__put(2, pair[1]);
      assertFalse(name + ", inserted in a transient", caches(inserted));

      final Map.Transient<Object, Object> replaced = PersistentTrieMap.transientOf();
      replaced.__put(1, pair[0]);
      replaced.__put(1, pair[1]);
      assertFalse(name + ", replaced in a transient", caches(replaced));
      replaced.__put(1, pair[0]);
      assertTrue(name + ", replaced back in a transient", caches(replaced));

      final Map.Immutable<Object, Object> map = empty().__put(1, pair[0]);
      assertTrue(name, caches(map));
      final Map.Immutable<Object, Object> persistentReplaced = map.__put(1, pair[1]);
      assertFalse(name + ", replaced in a persistent map", caches(persistentReplaced));
      assertTrue(name + ", replaced back in a persistent map",
              caches(persistentReplaced.__put(1, pair[0])));
      assertTrue(name + ", removed from a persistent map",
              caches(persistentReplaced.__put(2, 2).__remove(1)));

      final Map.Transient<Object, Object> removed = persistentReplaced.asTransient();
      removed.__put(2, pair[0]);
      removed.__remove(1);
      assertTrue(name + ", removed from a transient", caches(removed));
    }
    final Mutable mutable = (Mutable) unstableVector.get(0);
    final Map.Immutable<Object, Object> map =
            empty().__put(1, stableVector).__put(1, unstableVector);
    final int before = map.hashCode();
    mutable.value++;
    assertNotEquals(before, map.hashCode());
    assertEquals(expectedHashCode(map), map.hashCode());
  }

  @Test
  public void vectorValuesAreHashedOnlyWhenTheyFirstEnterAMap() {
    for (boolean stable : new boolean[]{true, false}) {
      final String name = stable ? "with stable elements" : "with unstable elements";
      final Counters counters = new Counters();
      Vector.Immutable<Object> vector = Vector.Immutable.of();
      for (int i = 0; i < 100; i++) {
        vector = vector.pushBack(stable ? new Marked(i, counters) : new Mutable(i, counters));
      }
      counters.hashCodes = 0;
      final Map.Immutable<Object, Object> map = empty().__put(1, vector).__put(3, 3);
      assertEquals("element hashCode calls of the insert of a vector " + name, 100,
              counters.hashCodes);
      assertEquals("caches the hash code of a map of a vector " + name, stable, caches(map));
      counters.hashCodes = 0;
      map.__put(2, vector).__remove(1).__put(2, vector).__put(1, vector).__put(1, 1)
              .__put(3, 4).__remove(3).__remove(2);
      final Map.Transient<Object, Object> builder = map.asTransient();
      builder.__put(2, vector);
      builder.__put(1, vector);
      builder.__put(1, 2);
      builder.__put(3, 5);
      builder.__remove(2);
      builder.__remove(3);
      builder.freeze();
      assertEquals("element hashCode calls of the edits after the insert of a vector " + name, 0,
              counters.hashCodes);
      assertEquals(name, expectedHashCode(map), map.hashCode());

      final Vector.Immutable<Object> hashed = vector.pushBack(-1);
      hashed.hashCode();
      counters.hashCodes = 0;
      final Map.Transient<Object, Object> other = PersistentTrieMap.transientOf();
      other.__put(1, hashed);
      other.__remove(1);
      empty().__put(1, hashed).__put(1, 1).__put(2, hashed).__remove(2);
      assertEquals("element hashCode calls of edits with a vector hashed before " + name, 0,
              counters.hashCodes);
    }
  }

  private static <T> T withoutStackOverflow(String name, Supplier<T> edit) {
    try {
      return edit.get();
    } catch (StackOverflowError e) {
      throw new AssertionError(name + " overflows the stack", e);
    }
  }

  private static Vector.Immutable<Object> withOnlyTheFirstElementInTheTree(Object first) {
    Vector.Immutable<Object> vector = Vector.Immutable.of();
    for (int i = 0; i < 70; i++) {
      vector = vector.pushBack(i == 0 ? first : i);
    }
    final PersistentRelaxedVector<Object> prv = (PersistentRelaxedVector<Object>) vector;
    assertTrue("the first element sits in the tree",
            prv.head.length == 0 && prv.length > prv.tail.length);
    return vector;
  }

  @Test
  public void valuesThatReferToTheirMapCanBeRemovedAndReplaced() {
    final java.util.Map<String, Function<List<Object>, Object>> holders = new LinkedHashMap<>();
    holders.put("ArrayList", list -> list);
    holders.put("a vector of an ArrayList", Vector.Immutable::of);
    holders.put("a vector with an ArrayList in its tree",
            PersistentTrieMapHashCodeTest::withOnlyTheFirstElementInTheTree);
    holders.put("a map of an ArrayList", list -> PersistentTrieMap.of(0, list));
    for (java.util.Map.Entry<String, Function<List<Object>, Object>> holder : holders.entrySet()) {
      final String name = holder.getKey();
      final List<Object> list = new ArrayList<>();
      final Map.Immutable<Object, Object> map =
              empty().__put("k", holder.getValue().apply(list)).__put("j", 1);
      list.add(map);
      assertThrows(name + ", the cycle", StackOverflowError.class, map::hashCode);
      final Map.Immutable<Object, Object> removed =
              withoutStackOverflow(name + ", removed", () -> map.__remove("k"));
      assertEquals(name + ", removed", empty().__put("j", 1), removed);
      assertTrue(name + ", removed, caches", caches(removed));
      final Map.Immutable<Object, Object> replaced =
              withoutStackOverflow(name + ", replaced", () -> map.__put("k", 5));
      assertEquals(name + ", replaced", empty().__put("k", 5).__put("j", 1), replaced);
      assertTrue(name + ", replaced, caches", caches(replaced));
      final Map.Transient<Object, Object> removedInATransient = map.asTransient();
      withoutStackOverflow(name + ", removed in a transient",
              () -> removedInATransient.__remove("k"));
      assertTrue(name + ", removed in a transient, caches", caches(removedInATransient));
      assertEquals(name + ", removed in a transient", removed, removedInATransient.freeze());
      final Map.Transient<Object, Object> replacedInATransient = map.asTransient();
      withoutStackOverflow(name + ", replaced in a transient",
              () -> replacedInATransient.__put("k", 5));
      assertTrue(name + ", replaced in a transient, caches", caches(replacedInATransient));
      assertEquals(name + ", replaced in a transient", replaced, replacedInATransient.freeze());
    }
  }

  @Test
  public void nullKeysAndValuesHashToZeroAndKeepTheMapCaching() {
    final java.util.Map<Object, Object> expected = new HashMap<>();
    Map.Immutable<Object, Object> map = byPut(0, SIZE, i -> i, empty());
    final Map.Transient<Object, Object> builder = PersistentTrieMap.transientOf();
    for (int i = 0; i < SIZE; i++) {
      builder.__put(i, i);
      expected.put(i, i);
    }
    final Object[][] edits = {{5, null}, {SIZE, null}, {null, 1}, {null, null}, {0, null}};
    for (Object[] edit : edits) {
      final String name = "put " + edit[0] + "=" + edit[1];
      expected.put(edit[0], edit[1]);
      map = map.__put(edit[0], edit[1]);
      builder.__put(edit[0], edit[1]);
      for (java.util.Map<Object, Object> actual : List.of(map, builder)) {
        assertEquals(name, expected, actual);
        assertEquals(name + " hashCode", expected.hashCode(), actual.hashCode());
        assertTrue(name + " caches", caches(actual));
        assertTrue(name + " containsKey", actual.containsKey(edit[0]));
        assertEquals(name + " get", edit[1], actual.get(edit[0]));
      }
    }
    expected.remove(null);
    map = map.__remove(null);
    builder.__remove(null);
    final Map.Immutable<Object, Object> frozen = builder.freeze();
    for (java.util.Map<Object, Object> actual : List.of(map, frozen)) {
      assertEquals("remove null", expected, actual);
      assertFalse("remove null, containsKey", actual.containsKey(null));
      assertEquals("remove null, hashCode", expected.hashCode(), actual.hashCode());
      assertTrue("remove null, caches", caches(actual));
    }
  }

  private static final class TraceState {
    final Random random;
    final boolean onlyStable;
    final boolean collide;
    final IdentityHashMap<Object, Boolean> unstable = new IdentityHashMap<>();
    final List<Mutable> mutables = new ArrayList<>();
    final Counters directMutables = new Counters();
    int next = 1;
    int cachingChecks;
    int nonCachingChecks;
    int collidingChecks;

    TraceState(long seed) {
      random = new Random(seed);
      onlyStable = seed % 3 == 0;
      collide = seed % 2 == 0;
    }

    Object key() {
      if (random.nextInt(40) == 0) {
        return null;
      }
      final int value = random.nextInt(collide ? 120 : 600);
      return new CollidableInteger(value, collide && value >= 40 ? value % 8 : value * 31);
    }

    Object value() {
      if (random.nextInt(15) == 0) {
        return null;
      }
      final int id = next++;
      final int kind = random.nextInt(onlyStable ? 5 : 10);
      switch (kind) {
        case 0:
          return id;
        case 1:
          return "s" + id;
        case 2:
          return new Marked(id, new Counters());
        case 3:
          return Vector.Immutable.of(id).pushBack(-id);
        case 4:
          return PersistentTrieMap.of(id, id);
        case 5: {
          final Mutable mutable = new Mutable(id, directMutables);
          mutables.add(mutable);
          return unstableValue(mutable);
        }
        case 6:
          return unstableValue(new ArrayList<>(List.of(id)));
        case 7: {
          final Mutable mutable = new Mutable(id);
          mutables.add(mutable);
          return unstableValue(Vector.Immutable.of(mutable));
        }
        case 8: {
          final Mutable mutable = new Mutable(id);
          mutables.add(mutable);
          return unstableValue(PersistentTrieMap.of(id, mutable));
        }
        default:
          return unstableValue(Optional.of(id));
      }
    }

    Object unstableValue(Object value) {
      unstable.put(value, Boolean.TRUE);
      return value;
    }

    void check(String name, java.util.Map<Object, Object> map,
            java.util.Map<Object, Object> oracle) {
      assertEquals(name, oracle.size(), map.size());
      assertEquals(name, oracle, map);
      assertEquals(name, map, oracle);
      final boolean expectCaching = oracle.values().stream().noneMatch(unstable::containsKey);
      assertEquals(name + " caches", expectCaching, caches(map));
      assertEquals(name, oracle.hashCode(), map.hashCode());
      if (expectCaching) {
        cachingChecks++;
      } else {
        nonCachingChecks++;
      }
      final java.util.Set<Integer> hashes = new HashSet<>();
      for (Object key : oracle.keySet()) {
        if (!hashes.add(Objects.hashCode(key))) {
          collidingChecks++;
          break;
        }
      }
    }
  }

  @Test
  public void randomTracesAgreeWithHashMap() {
    int cachingChecks = 0;
    int nonCachingChecks = 0;
    int collidingChecks = 0;
    int mutationsInAMap = 0;
    for (long seed = 0; seed < 200; seed++) {
      final TraceState state = new TraceState(seed);
      Map.Immutable<Object, Object> map = empty();
      final java.util.Map<Object, Object> oracle = new HashMap<>();
      Map.Transient<Object, Object> builder = null;
      final List<Map.Immutable<Object, Object>> snapshots = new ArrayList<>();
      final List<java.util.Map<Object, Object>> snapshotOracles = new ArrayList<>();
      for (int step = 0; step < 400; step++) {
        final String name = "seed " + seed + ", step " + step;
        final int operation = state.random.nextInt(20);
        if (operation < 8) {
          final Object key = state.key();
          final Object value = state.value();
          oracle.put(key, value);
          if (builder != null) {
            builder.__put(key, value);
          } else {
            map = map.__put(key, value);
          }
        } else if (operation < 12) {
          final Object key = state.random.nextBoolean() && !oracle.isEmpty()
                  ? new ArrayList<>(oracle.keySet()).get(state.random.nextInt(oracle.size()))
                  : state.key();
          oracle.remove(key);
          if (builder != null) {
            builder.__remove(key);
          } else {
            map = map.__remove(key);
          }
        } else if (operation < 14) {
          if (builder == null) {
            builder = map.asTransient();
          } else {
            map = builder.freeze();
            builder = null;
          }
        } else if (operation < 16) {
          if (!state.mutables.isEmpty()) {
            final Mutable mutable =
                    state.mutables.get(state.random.nextInt(state.mutables.size()));
            final int before = oracle.hashCode();
            mutable.value += 1_000_000;
            if (before != oracle.hashCode()) {
              mutationsInAMap++;
            }
          }
        } else if (operation < 17) {
          snapshots.add(builder != null ? builder.freeze() : map);
          if (builder != null) {
            map = snapshots.get(snapshots.size() - 1);
            builder = map.asTransient();
          }
          snapshotOracles.add(new HashMap<>(oracle));
        } else {
          state.check(name, builder != null ? builder : map, oracle);
          if (!snapshots.isEmpty()) {
            final int index = state.random.nextInt(snapshots.size());
            state.check(name + ", snapshot " + index, snapshots.get(index),
                    snapshotOracles.get(index));
            final java.util.Map<Object, Object> current = builder != null ? builder : map;
            assertEquals(name + ", equals of snapshot " + index,
                    oracle.equals(snapshotOracles.get(index)),
                    current.equals(snapshots.get(index)));
            assertEquals(name + ", equals of snapshot " + index + ", reversed",
                    snapshotOracles.get(index).equals(oracle),
                    snapshots.get(index).equals(current));
          }
        }
      }
      state.check("seed " + seed + ", end", builder != null ? builder : map, oracle);
      cachingChecks += state.cachingChecks;
      nonCachingChecks += state.nonCachingChecks;
      collidingChecks += state.collidingChecks;
    }
    assertTrue("checks of caching maps: " + cachingChecks, cachingChecks > 4_000);
    assertTrue("checks of non-caching maps: " + nonCachingChecks, nonCachingChecks > 7_000);
    assertTrue("checks with keys of equal hash codes: " + collidingChecks,
            collidingChecks > 5_000);
    assertTrue("mutations of values held in a map: " + mutationsInAMap, mutationsInAMap > 1_500);
  }

  private static Map.Immutable<Object, Object> randomMap(TraceState state, int size,
          java.util.Map<Object, Object> oracle) {
    Map.Immutable<Object, Object> map = empty();
    for (int i = 0; i < size; i++) {
      final Object key = state.key();
      final Object value = state.value();
      oracle.put(key, value);
      map = map.__put(key, value);
    }
    return map;
  }

  private static Map.Immutable<Object, Object> edited(TraceState state,
          Map.Immutable<Object, Object> map, java.util.Map<Object, Object> oracle, int edits) {
    final List<Object> keys = new ArrayList<>(oracle.keySet());
    for (int i = 0; i < edits; i++) {
      final int choice = keys.isEmpty() ? 2 : state.random.nextInt(3);
      if (choice == 0) {
        final Object key = keys.get(state.random.nextInt(keys.size()));
        final Object value = state.value();
        oracle.put(key, value);
        map = map.__put(key, value);
      } else if (choice == 1) {
        final Object key = keys.get(state.random.nextInt(keys.size()));
        oracle.remove(key);
        map = map.__remove(key);
      } else {
        final Object key = state.key();
        final Object value = state.value();
        oracle.put(key, value);
        map = map.__put(key, value);
      }
    }
    return map;
  }

  private static int rootSlot(Object key) {
    return PersistentTrieMap.CompactMapNode.mask(Objects.hashCode(key), 0);
  }

  private static Map.Immutable<Object, Object> inOtherRootSlots(TraceState state,
          java.util.Set<Object> keys, java.util.Map<Object, Object> oracle) {
    final java.util.Set<Integer> used = new HashSet<>();
    for (Object key : keys) {
      used.add(rootSlot(key));
    }
    Map.Immutable<Object, Object> map = empty();
    for (int attempt = 0; attempt < 60 && oracle.size() < 6; attempt++) {
      final Object key = state.key();
      if (!used.contains(rootSlot(key))) {
        final Object value = state.value();
        oracle.put(key, value);
        map = map.__put(key, value);
      }
    }
    return map;
  }

  @Test
  public void randomCombinationsOfTriesAgreeWithHashMap() {
    final String[] operations = {"__putAll", "__mergeAll keeping the existing value",
        "__mergeAll taking the incoming value", "__mergeAll with a new value"};
    int cachingResults = 0;
    int nonCachingResults = 0;
    int disjointRoots = 0;
    int smallIncoming = 0;
    int sharedStructure = 0;
    for (long seed = 0; seed < 1_000; seed++) {
      final TraceState state = new TraceState(seed);
      final int kind = state.random.nextInt(5);
      final java.util.Map<Object, Object> receiverOracle = new HashMap<>();
      Map.Immutable<Object, Object> receiver = randomMap(state,
              kind == 3 ? state.random.nextInt(8) : state.random.nextInt(400), receiverOracle);
      final java.util.Map<Object, Object> incomingOracle = new HashMap<>();
      final Map.Immutable<Object, Object> incoming;
      if (kind == 0) {
        incomingOracle.putAll(receiverOracle);
        incoming = edited(state, receiver, incomingOracle, 1 + state.random.nextInt(20));
        sharedStructure++;
      } else if (kind == 1) {
        incoming = randomMap(state, state.random.nextInt(400), incomingOracle);
      } else if (kind == 2) {
        incoming = randomMap(state, 1 + state.random.nextInt(3), incomingOracle);
        if (receiver.size() / 32 > incoming.size()) {
          smallIncoming++;
        }
      } else if (kind == 3) {
        incoming = inOtherRootSlots(state, receiverOracle.keySet(), incomingOracle);
        if (!receiver.isEmpty() && !incoming.isEmpty()) {
          disjointRoots++;
        }
      } else {
        incomingOracle.putAll(receiverOracle);
        incoming = receiver;
        receiver = edited(state, receiver, receiverOracle, 1 + state.random.nextInt(20));
        sharedStructure++;
      }

      for (int operation = 0; operation < operations.length; operation++) {
        final String name = "seed " + seed + ", " + operations[operation];
        final IdentityHashMap<Object, IdentityHashMap<Object, Object>> resolved =
                new IdentityHashMap<>();
        final BiFunction<Object, Object, Object> resolver;
        if (operation == 1) {
          resolver = (existing, value) -> existing;
        } else if (operation == 2) {
          resolver = (existing, value) -> value;
        } else {
          resolver = (existing, value) -> {
            final IdentityHashMap<Object, Object> byValue =
                    resolved.computeIfAbsent(existing, unused -> new IdentityHashMap<>());
            if (!byValue.containsKey(value)) {
              byValue.put(value, state.value());
            }
            return byValue.get(value);
          };
        }

        final java.util.Map<Object, Object> oracle = new HashMap<>(receiverOracle);
        for (java.util.Map.Entry<Object, Object> entry : incomingOracle.entrySet()) {
          final boolean common = oracle.containsKey(entry.getKey());
          oracle.put(entry.getKey(), operation == 0 || !common ? entry.getValue()
                  : resolver.apply(oracle.get(entry.getKey()), entry.getValue()));
        }

        final long hashCodesBefore = state.directMutables.hashCodes;
        final Map.Immutable<Object, Object> result = operation == 0
                ? receiver.__putAll(incoming) : receiver.__mergeAll(incoming, resolver);
        assertEquals(name + ", hashCode calls on values without stable hash codes",
                hashCodesBefore, state.directMutables.hashCodes);

        state.check(name, result, oracle);
        state.check(name + ", receiver", receiver, receiverOracle);
        state.check(name + ", incoming", incoming, incomingOracle);
        if (caches(result)) {
          cachingResults++;
        } else {
          nonCachingResults++;
        }

        Map.Immutable<Object, Object> stablePart = result;
        final java.util.Map<Object, Object> stableOracle = new HashMap<>(oracle);
        for (java.util.Map.Entry<Object, Object> entry : oracle.entrySet()) {
          if (state.unstable.containsKey(entry.getValue())) {
            stablePart = stablePart.__remove(entry.getKey());
            stableOracle.remove(entry.getKey());
          }
        }
        state.check(name + ", without its values without stable hash codes", stablePart,
                stableOracle);

        for (Mutable mutable : state.mutables) {
          mutable.value += 1_000_000;
        }
        state.check(name + ", after its mutable values changed", result, oracle);
      }
    }
    assertTrue("results that cache: " + cachingResults, cachingResults > 1_000);
    assertTrue("results that do not cache: " + nonCachingResults, nonCachingResults > 2_000);
    assertTrue("combinations of disjoint roots: " + disjointRoots, disjointRoots > 100);
    assertTrue("combinations with a small incoming map: " + smallIncoming, smallIncoming > 100);
    assertTrue("combinations of related maps: " + sharedStructure, sharedStructure > 300);
  }
}
