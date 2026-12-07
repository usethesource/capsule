/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Set;
import io.usethesource.capsule.StableHashCode;
import io.usethesource.capsule.Vector;
import io.usethesource.capsule.core.PersistentRelaxedVector.AbstractVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.ContentVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.InnerVectorNode;
import io.usethesource.capsule.core.PersistentRelaxedVector.TransientRelaxedVector;
import java.lang.reflect.Field;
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
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.Timeout;

public class PersistentRelaxedVectorHashCodeTest {

  @Rule public final Timeout timeout = Timeout.seconds(10);

  private enum Suit {
    CLUBS,
    HEARTS {
      @Override
      public String toString() {
        return "hearts";
      }
    }
  }

  private static final class IdentityHashed {}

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

  private static final class Mutable {
    int value;

    Mutable(int value) {
      this.value = value;
    }

    @Override
    public boolean equals(Object other) {
      return other instanceof Mutable && ((Mutable) other).value == value;
    }

    @Override
    public int hashCode() {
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
      return other instanceof MutableDecimal
          && super.equals(other)
          && ((MutableDecimal) other).offset == offset;
    }

    @Override
    public int hashCode() {
      return super.hashCode() + offset;
    }
  }

  private static final class Counters {
    long hashCodes;
    long equalities;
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

  private static PersistentRelaxedVector<Object> withHeadTreeAndTail(IntFunction<?> element) {
    Vector.Immutable<Object> vector = Vector.Immutable.of();
    for (int i = 0; i < 1000; i++) {
      vector = vector.pushBack(element.apply(i));
    }
    for (int i = 1; i <= 5; i++) {
      vector = vector.pushFront(element.apply(-i));
    }
    final PersistentRelaxedVector<Object> result = (PersistentRelaxedVector<Object>) vector;
    assertTrue(
        result.head.length > 0
            && result.tail.length > 0
            && result.length > result.head.length + result.tail.length);
    return result;
  }

  private static int deepListHashCode(List<?> list) {
    int hash = 1;
    for (Object element : list) {
      hash =
          31 * hash
              + (element instanceof List
                  ? deepListHashCode((List<?>) element)
                  : Objects.hashCode(element));
    }
    return hash;
  }

  private static int[] headTreeAndTailIndices(PersistentRelaxedVector<?> vector) {
    return new int[] {0, vector.head.length, vector.length / 2, vector.length - 1};
  }

  private static Map<String, IntFunction<?>> stablePayloads() {
    final Map<String, IntFunction<?>> payloads = new LinkedHashMap<>();
    payloads.put("Object", i -> new Object());
    payloads.put("a class without its own hashCode", i -> new IdentityHashed());
    payloads.put("int[]", i -> new int[] {i});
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
    payloads.put(
        "OffsetTime",
        i -> OffsetTime.of(LocalTime.ofSecondOfDay(Math.floorMod(i, 86_400)), ZoneOffset.UTC));
    payloads.put(
        "OffsetDateTime", i -> OffsetDateTime.ofInstant(Instant.ofEpochSecond(i), ZoneOffset.UTC));
    payloads.put(
        "ZonedDateTime",
        i -> ZonedDateTime.ofInstant(Instant.ofEpochSecond(i), ZoneId.of("Europe/Amsterdam")));
    payloads.put("ZoneOffset", i -> ZoneOffset.ofTotalSeconds(Math.floorMod(i, 64_800)));
    payloads.put("Year", i -> Year.of(2000 + i));
    payloads.put("YearMonth", i -> YearMonth.of(2000 + i, 1 + Math.floorMod(i, 12)));
    payloads.put("MonthDay", i -> MonthDay.of(1 + Math.floorMod(i, 12), 1 + Math.floorMod(i, 28)));
    payloads.put("PersistentTrieSet", i -> PersistentTrieSet.of(i));
    payloads.put("PersistentTrieMap", i -> PersistentTrieMap.of(i, i));
    payloads.put("a class that implements StableHashCode", i -> new Marked(i, new Counters()));
    payloads.put(
        "a subclass of a class that implements StableHashCode",
        i -> new MarkedSubclass(i, new Counters()));
    payloads.put("vectors of Integer", i -> Vector.Immutable.of(i).pushBack(i));
    payloads.put(
        "mixed stable classes",
        i -> {
          switch (Math.floorMod(i, 4)) {
            case 0:
              return i;
            case 1:
              return "s" + i;
            case 2:
              return Suit.CLUBS;
            default:
              return new IdentityHashed();
          }
        });
    return payloads;
  }

  @Test
  public void vectorsOfElementsWithStableHashCodesCacheTheirHashCode() {
    for (Map.Entry<String, IntFunction<?>> payload : stablePayloads().entrySet()) {
      final String name = payload.getKey();
      final PersistentRelaxedVector<Object> vector = withHeadTreeAndTail(payload.getValue());
      assertFalse(name, vector.hasCachedHashCode());
      final int hash = vector.hashCode();
      assertTrue("caches the hash code of a vector of " + name, vector.hasCachedHashCode());
      assertTrue(
          "caches the hash code of the tree of a vector of " + name,
          vector.root.hasCachedHashCode());
      assertEquals(name, new ArrayList<>(vector).hashCode(), hash);
      assertEquals(name, hash, vector.hashCode());
    }
  }

  @Test
  public void vectorsOfElementsWithoutStableHashCodesDoNotCacheTheirHashCode() {
    final Map<String, IntFunction<?>> payloads = new LinkedHashMap<>();
    payloads.put("ArrayList", i -> new ArrayList<>(List.of(i)));
    payloads.put("a mutable class with its own hashCode", Mutable::new);
    payloads.put("a subclass of BigDecimal", MutableDecimal::new);
    payloads.put("Set.Transient", i -> PersistentTrieSet.transientOf(i));
    payloads.put("Map.Transient", i -> PersistentTrieMap.transientOf(i, i));
    payloads.put("SetMultimap.Immutable", i -> PersistentTrieSetMultimap.of(i, i));
    payloads.put(
        "BinaryRelation.Immutable",
        i -> PersistentBidirectionalTrieSetMultimap.of().__insert(i, i));
    payloads.put(
        "Vector.Transient",
        i -> {
          final Vector.Transient<Integer> builder = Vector.Transient.of();
          builder.pushBack(i);
          return builder;
        });
    payloads.put("Optional", Optional::of);
    payloads.put("vectors of ArrayList", i -> Vector.Immutable.of(new ArrayList<>(List.of(i))));
    payloads.put("a class that overrides equals but not hashCode", EqualsWithoutHashCode::new);
    payloads.put("null and ArrayList", i -> i % 3 == 0 ? null : new ArrayList<>(List.of(i)));
    payloads.put("maps with a mutable value", i -> PersistentTrieMap.of(i, new Mutable(i)));
    for (Map.Entry<String, IntFunction<?>> payload : payloads.entrySet()) {
      final String name = payload.getKey();
      final PersistentRelaxedVector<Object> vector = withHeadTreeAndTail(payload.getValue());
      assertEquals(name, new ArrayList<>(vector).hashCode(), vector.hashCode());
      assertFalse(
          "does not cache the hash code of a vector of " + name, vector.hasCachedHashCode());
    }
  }

  @Test
  public void hashCodeReflectsMutatedElements() {
    final Map<String, MutablePayload> payloads = new LinkedHashMap<>();
    payloads.put(
        "ArrayList",
        new MutablePayload(i -> new ArrayList<>(List.of(i)), e -> ((List<Object>) e).add(7)));
    payloads.put(
        "a mutable class with its own hashCode",
        new MutablePayload(Mutable::new, e -> ((Mutable) e).value += 1_000_000));
    payloads.put(
        "a subclass of BigDecimal",
        new MutablePayload(MutableDecimal::new, e -> ((MutableDecimal) e).offset++));
    payloads.put(
        "Set.Transient",
        new MutablePayload(
            i -> PersistentTrieSet.transientOf(i),
            e -> ((Set.Transient<Object>) e).__insert(-1_000_000)));
    payloads.put(
        "vectors of a mutable class",
        new MutablePayload(
            i -> Vector.Immutable.of(new Mutable(i)),
            e -> ((Mutable) ((Vector<?>) e).get(0)).value += 1_000_000));
    payloads.put(
        "maps with a mutable value",
        new MutablePayload(
            i -> PersistentTrieMap.of(i, new Mutable(i)),
            e -> ((Mutable) ((Map<?, ?>) e).values().iterator().next()).value += 1_000_000));
    for (Map.Entry<String, MutablePayload> payload : payloads.entrySet()) {
      final PersistentRelaxedVector<Object> vector = withHeadTreeAndTail(payload.getValue().create);
      for (int index : headTreeAndTailIndices(vector)) {
        final String name = payload.getKey() + " mutated at " + index;
        final int before = vector.hashCode();
        payload.getValue().mutate.accept(vector.get(index));
        assertNotEquals(name, before, new ArrayList<>(vector).hashCode());
        assertEquals(name, new ArrayList<>(vector).hashCode(), vector.hashCode());
      }
    }
  }

  @Test
  public void hashCodeRecomputesOnlyTheLeavesThatHoldElementsWithoutStableHashCodes() {
    final Counters counters = new Counters();
    final int[] indices = headTreeAndTailIndices(withHeadTreeAndTail(i -> i));
    for (int index : indices) {
      final ArrayList<Integer> unstable = new ArrayList<>();
      final PersistentRelaxedVector<Object> vector =
          withHeadTreeAndTail(i -> i == index - 5 ? unstable : new Marked(i, counters));
      vector.hashCode();
      unstable.add(1);
      final int expected = new ArrayList<>(vector).hashCode();
      counters.hashCodes = 0;
      assertEquals("hash code after mutating the element at " + index, expected, vector.hashCode());
      assertFalse(vector.hasCachedHashCode());
      assertTrue(
          "element hashCode calls with a mutable element at " + index + ": " + counters.hashCodes,
          counters.hashCodes <= 3 * 32);
    }
  }

  @Test
  public void markedElementsAreHashedOnceAndUpdatesRehashOnlyTheChangedPart() {
    final Counters counters = new Counters();
    final PersistentRelaxedVector<Object> vector =
        withHeadTreeAndTail(i -> new Marked(i, counters));
    final int expected = new ArrayList<>(vector).hashCode();
    counters.hashCodes = 0;
    assertEquals(expected, vector.hashCode());
    assertEquals("element hashCode calls of the first hashCode", vector.size(), counters.hashCodes);
    assertEquals(expected, vector.hashCode());
    assertEquals(
        "element hashCode calls of the second hashCode", vector.size(), counters.hashCodes);
    for (int index : headTreeAndTailIndices(vector)) {
      final Vector.Immutable<Object> updated = vector.update(index, new Marked(-index, counters));
      final int expectedUpdated = new ArrayList<>(updated).hashCode();
      counters.hashCodes = 0;
      assertEquals(expectedUpdated, updated.hashCode());
      assertTrue(
          "element hashCode calls after an update at " + index + ": " + counters.hashCodes,
          counters.hashCodes <= 3 * 32);
    }
  }

  private static PersistentRelaxedVector<Object> deepTreeOfMarked(Counters counters) {
    Vector.Immutable<Object> vector = Vector.Immutable.of();
    for (int i = 0; i < 10_000; i++) {
      vector = vector.pushBack(new Marked(i, counters));
    }
    for (int i = 1; i <= 5; i++) {
      vector = vector.pushFront(new Marked(-i, counters));
    }
    final PersistentRelaxedVector<Object> result = (PersistentRelaxedVector<Object>) vector;
    assertEquals(
        "the children of the root are inner nodes",
        2 * PersistentRelaxedVector.BIT_PARTITION_SIZE,
        result.shift);
    assertTrue(
        "the vector has a head and a tail", result.head.length > 0 && result.tail.length > 0);
    return result;
  }

  @Test
  public void updatesOfADeepTreeCacheTheirHashCodeFromTheCachedSubtrees() {
    final Counters counters = new Counters();
    PersistentRelaxedVector<Object> vector = deepTreeOfMarked(counters);
    for (int leaf = 0; leaf < 32; leaf++) {
      final int start = vector.head.length + 32 * leaf;
      vector =
          withListHashCodeZero(vector, start, start + 32, value -> new Marked(value, counters));
    }
    vector.hashCode();
    final InnerVectorNode<?> firstChild =
        (InnerVectorNode<?>) ((InnerVectorNode<?>) vector.root).content[0];
    for (Object leaf : firstChild.content) {
      assertFalse(
          "caches the hash code 0 of a leaf below the first child of the root",
          ((ContentVectorNode<?>) leaf).hasCachedHashCode());
    }
    assertTrue("caches the hash code of the vector before the update", vector.hasCachedHashCode());
    final AbstractVectorNode<?>[] children = ((InnerVectorNode<?>) vector.root).content;
    for (AbstractVectorNode<?> child : children) {
      assertTrue(
          "caches the hash code of the inner nodes below the root", child.hasCachedHashCode());
    }
    final PersistentRelaxedVector<Object> updated =
        (PersistentRelaxedVector<Object>)
            vector.update(vector.length / 2, new Marked(-1, counters));
    final AbstractVectorNode<?>[] updatedChildren = ((InnerVectorNode<?>) updated.root).content;
    assertEquals(children.length, updatedChildren.length);
    int shared = 0;
    for (int slot = 0; slot < children.length; slot++) {
      shared += updatedChildren[slot] == children[slot] ? 1 : 0;
    }
    assertEquals(
        "inner nodes below the root that the updated vector shares", children.length - 1, shared);
    assertSame("first child of the root after the update", children[0], updatedChildren[0]);
    final int expected = new ArrayList<>(updated).hashCode();
    counters.hashCodes = 0;
    assertEquals(expected, updated.hashCode());
    assertTrue(
        "element hashCode calls of the first hashCode: " + counters.hashCodes,
        counters.hashCodes <= 3 * 32);
    assertTrue("caches the hash code of the updated vector", updated.hasCachedHashCode());
    counters.hashCodes = 0;
    assertEquals(expected, updated.hashCode());
    assertEquals("element hashCode calls of the second hashCode", 0, counters.hashCodes);
  }

  @Test
  public void anUpdateSkipsASharedSubtreeWithZeroHashesAtTwoLevels() {
    final Counters counters = new Counters();
    PersistentRelaxedVector<Object> vector = deepTreeOfMarked(counters);
    final int start = vector.head.length;
    final int end = start + 32 * 32;
    final IntFunction<Marked> marked = value -> new Marked(value, counters);
    // Cancel the first 31 leaf hashes and then the hash of the whole parent.
    for (int i = start; i < end - 32; i += 32) {
      vector = withListHashCodeZero(vector, i, i + 32, marked);
    }
    vector = withListHashCodeZero(vector, start, end, marked);
    assertEquals(0, listHashCodeOf(vector, start, end));
    vector.hashCode();

    final Vector.Immutable<Object> updated = vector.update(end, marked.apply(-1));
    final int expected = new ArrayList<>(updated).hashCode();
    counters.hashCodes = 0;
    assertEquals(expected, updated.hashCode());
    assertTrue("element hashCode calls: " + counters.hashCodes, counters.hashCodes <= 3 * 32);
  }

  @Test
  public void anInnerNodeWithAMutableElementDoesNotCacheZero() {
    final Counters counters = new Counters();
    PersistentRelaxedVector<Object> vector = deepTreeOfMarked(counters);
    final int start = vector.head.length;
    final Mutable item = new Mutable(1);
    vector = (PersistentRelaxedVector<Object>) vector.update(start, item);
    vector =
        withListHashCodeZero(vector, start, start + 32 * 32, value -> new Marked(value, counters));
    assertEquals(0, listHashCodeOf(vector, start, start + 32 * 32));
    final int before = vector.hashCode();
    item.value++;
    final int expected = new ArrayList<>(vector).hashCode();
    assertNotEquals(before, expected);
    assertEquals(expected, vector.hashCode());
  }

  @Test
  public void nestedVectorsHaveStableHashCodesWhenTheirElementsHave() {
    final List<PersistentRelaxedVector<Object>> inner = new ArrayList<>();
    final PersistentRelaxedVector<Object> outer =
        withHeadTreeAndTail(i -> {
          final PersistentRelaxedVector<Object> element = withHeadTreeAndTail(j -> i + j);
          inner.add(element);
          return element;
        });
    for (PersistentRelaxedVector<Object> element : inner) {
      assertFalse(element.hasCachedHashCode());
    }
    final int hash = outer.hashCode();
    assertTrue("caches the hash code of the outer vector", outer.hasCachedHashCode());
    for (PersistentRelaxedVector<Object> element : inner) {
      assertTrue("caches the hash code of an inner vector", element.hasCachedHashCode());
    }
    assertEquals(new ArrayList<>(outer).hashCode(), hash);

    final PersistentRelaxedVector<Object> outerOfMutable =
        withHeadTreeAndTail(i -> withHeadTreeAndTail(Mutable::new));
    assertEquals(new ArrayList<>(outerOfMutable).hashCode(), outerOfMutable.hashCode());
    assertFalse(
        "does not cache the hash code of a vector of vectors of a mutable class",
        outerOfMutable.hasCachedHashCode());
  }

  private static int listHashCodeOf(List<?> list, int from, int to) {
    int hash = 1;
    for (int index = from; index < to; index++) {
      hash = 31 * hash + Objects.hashCode(list.get(index));
    }
    return hash;
  }

  private static PersistentRelaxedVector<Object> withListHashCodeZero(
      PersistentRelaxedVector<Object> vector, int from, int end, IntFunction<?> element) {
    return (PersistentRelaxedVector<Object>)
        vector.update(end - 1, element.apply(-31 * listHashCodeOf(vector, from, end - 1)));
  }

  @Test
  public void vectorsWithTheHashCodeZeroCacheIt() {
    final Counters counters = new Counters();
    final PersistentRelaxedVector<Object> vector = deepTreeOfMarked(counters);
    final PersistentRelaxedVector<Object> zero =
        withListHashCodeZero(vector, 0, vector.length, value -> new Marked(value, counters));
    assertEquals("List hash code of the vector", 0, new ArrayList<>(zero).hashCode());
    assertEquals(0, zero.hashCode());
    assertTrue("caches the hash code 0", zero.hasCachedHashCode());
    counters.hashCodes = 0;
    assertEquals(0, zero.hashCode());
    assertEquals("element hashCode calls of the second hashCode", 0, counters.hashCodes);

    final PersistentRelaxedVector<Object> mutables = withHeadTreeAndTail(Mutable::new);
    final PersistentRelaxedVector<Object> unstableZero =
        withListHashCodeZero(mutables, 0, mutables.length, Mutable::new);
    assertEquals("hash code of the vector of a mutable class", 0, unstableZero.hashCode());
    ((Mutable) unstableZero.get(unstableZero.length / 2)).value++;
    assertEquals(
        "hash code of the vector of a mutable class after a mutation",
        new ArrayList<>(unstableZero).hashCode(),
        unstableZero.hashCode());
  }

  @Test
  public void nestedVectorsWithTheHashCodeZeroHaveStableHashCodes() {
    final PersistentRelaxedVector<Object> integers = withHeadTreeAndTail(j -> j);
    final PersistentRelaxedVector<Object> zero =
        withListHashCodeZero(integers, 0, integers.length, value -> value);
    final Map<String, IntFunction<?>> payloads = new LinkedHashMap<>();
    payloads.put("vectors without a tree", i -> Vector.Immutable.of(-31));
    payloads.put("a vector with a tree", i -> i == 500 ? zero : i);
    for (Map.Entry<String, IntFunction<?>> payload : payloads.entrySet()) {
      final String name = payload.getKey();
      final PersistentRelaxedVector<Object> outer = withHeadTreeAndTail(payload.getValue());
      final Object nested = outer.get(505);
      assertTrue(name, nested instanceof PersistentRelaxedVector);
      assertFalse(
          name + " before the outer vector is hashed",
          ((PersistentRelaxedVector<?>) nested).hasCachedHashCode());
      final int hash = outer.hashCode();
      assertTrue(
          "caches the hash code of a vector that holds " + name + " with the hash code 0",
          outer.hasCachedHashCode());
      assertEquals("hash code of " + name, 0, nested.hashCode());
      assertEquals(name, deepListHashCode(outer), hash);
    }
  }

  @Test
  public void nestedVectorsWithOneElementWithoutAStableHashCodeAreNotStable() {
    final String[] parts = {"head", "tree", "tail"};
    final int[] values = {-3, 500, 999};
    for (int part = 0; part < parts.length; part++) {
      final int unstableAt = values[part];
      final Mutable mutable = new Mutable(unstableAt);
      final PersistentRelaxedVector<Object> inner =
          withHeadTreeAndTail(j -> j == unstableAt ? mutable : j);
      final String name = "an inner vector with a mutable element in its " + parts[part];
      final int index = inner.indexOf(mutable);
      assertEquals(
          name,
          part,
          index < inner.head.length ? 0 : index < inner.length - inner.tail.length ? 1 : 2);
      final PersistentRelaxedVector<Object> outer = withHeadTreeAndTail(i -> i == 500 ? inner : i);
      assertEquals(name, deepListHashCode(outer), outer.hashCode());
      mutable.value += 1_000_000;
      assertEquals(name + ", after a mutation", deepListHashCode(outer), outer.hashCode());
    }
  }

  @Test
  public void leavesThatMixCachedAndUncachedNestedVectorsAreNotCached() {
    final Vector.Immutable<Object> cached = Vector.Immutable.<Object>of(1).pushBack(2);
    cached.hashCode();
    for (boolean cachedFirst : new boolean[] {true, false}) {
      final String order = cachedFirst ? "cached vector first" : "uncached vector first";
      final List<Object> mutable = new ArrayList<>(List.of(3));
      final PersistentRelaxedVector<Object> outer =
          withHeadTreeAndTail(i ->
              (Math.floorMod(i, 2) == 0) == cachedFirst ? cached : Vector.Immutable.of(mutable));
      final Object firstOfTree = outer.get(outer.head.length);
      assertEquals(order, cachedFirst, firstOfTree == cached);
      assertEquals(order, deepListHashCode(outer), outer.hashCode());
      mutable.add(4);
      assertEquals(order + ", after a mutation", deepListHashCode(outer), outer.hashCode());
      assertFalse(order, outer.root.hasCachedHashCode());
    }
  }

  @Test
  public void equalsOfElementsThatOverrideOnlyEqualsDoesNotDependOnHashing() {
    final PersistentRelaxedVector<Object> vector = withHeadTreeAndTail(EqualsWithoutHashCode::new);
    final PersistentRelaxedVector<Object> other = withHeadTreeAndTail(EqualsWithoutHashCode::new);
    assertTrue(vector.equals(other));
    vector.hashCode();
    other.hashCode();
    assertTrue("equals after both vectors were hashed", vector.equals(other));
  }

  @Test
  public void hashCodeCoversATreeOfOneElement() {
    Vector.Immutable<Object> vector = Vector.Immutable.of();
    for (int i = 0; i < 96; i++) {
      vector = vector.pushBack(i);
    }
    for (int i = 0; i < 63; i++) {
      vector = vector.delete(1);
    }
    final PersistentRelaxedVector<Object> result = (PersistentRelaxedVector<Object>) vector;
    assertEquals(1, result.length - result.head.length - result.tail.length);
    assertEquals(new ArrayList<>(result).hashCode(), result.hashCode());
  }

  @Test
  public void nullAndZeroHashCodeElementsHaveStableHashCodes() {
    final Map<String, IntFunction<?>> payloads = new LinkedHashMap<>();
    payloads.put("null", i -> null);
    payloads.put("null and Integer", i -> i % 3 == 0 ? null : i);
    payloads.put("null, Integer and String", i -> i % 3 == 0 ? null : i % 3 == 1 ? i : "s" + i);
    payloads.put("Integer zero", i -> 0);
    payloads.put("the empty String", i -> "");
    for (Map.Entry<String, IntFunction<?>> payload : payloads.entrySet()) {
      final String name = payload.getKey();
      final PersistentRelaxedVector<Object> vector = withHeadTreeAndTail(payload.getValue());
      assertEquals(name, new ArrayList<>(vector).hashCode(), vector.hashCode());
      assertTrue("caches the hash code of a vector of " + name, vector.hasCachedHashCode());
      assertTrue(
          "caches the hash code of the tree of a vector of " + name,
          vector.root.hasCachedHashCode());
    }
  }

  @Test
  public void nodesWithTheHashCodeZeroDoNotStopTheNodesAboveThemFromCaching() {
    final Counters counters = new Counters();
    final PersistentRelaxedVector<Object> vector = deepTreeOfMarked(counters);
    final int treeStart = vector.head.length;
    final int treeEnd = vector.length - vector.tail.length;
    final String[] names = {"a leaf", "an inner node", "the root"};
    final int[] sizes = {32, 1024, treeEnd - treeStart};
    for (int depth = 0; depth < names.length; depth++) {
      final String name = names[depth];
      final int end = treeStart + sizes[depth];
      final PersistentRelaxedVector<Object> updated =
          withListHashCodeZero(vector, treeStart, end, value -> new Marked(value, counters));
      final List<AbstractVectorNode<?>> path = new ArrayList<>(List.of(updated.root));
      for (int level = names.length - 1; level > depth; level--) {
        path.add(((InnerVectorNode<?>) path.get(path.size() - 1)).content[0]);
      }
      final AbstractVectorNode<?> node = path.remove(path.size() - 1);
      assertEquals("nodes above " + name, names.length - 1 - depth, path.size());
      final int nodeShift = depth * PersistentRelaxedVector.BIT_PARTITION_SIZE;
      assertEquals("elements of " + name, end - treeStart, node.checkInvariants(depth));
      assertSame("first element of " + name, updated.get(treeStart), node.get(0, nodeShift));
      assertSame(
          "last element of " + name,
          updated.get(end - 1),
          node.get(end - 1 - treeStart, nodeShift));
      assertEquals(
          "List hash code of the elements of " + name, 0, listHashCodeOf(updated, treeStart, end));
      final int expected = new ArrayList<>(updated).hashCode();
      assertNotEquals(name, 0, expected);
      assertEquals(name, expected, updated.hashCode());
      assertTrue("caches the hash code of the vector above " + name, updated.hasCachedHashCode());
      for (AbstractVectorNode<?> ancestor : path) {
        assertTrue("caches the hash code of the nodes above " + name, ancestor.hasCachedHashCode());
      }
      counters.hashCodes = 0;
      assertEquals(name, expected, updated.hashCode());
      assertEquals(
          "element hashCode calls of the second hashCode with " + name, 0, counters.hashCodes);
    }
  }

  @Test
  public void equalsRejectsVectorsWithDifferentCachedHashCodesWithoutComparingElements() {
    final Counters counters = new Counters();
    final PersistentRelaxedVector<Object> vector =
        withHeadTreeAndTail(i -> new Marked(i, counters));
    vector.hashCode();
    for (int index : headTreeAndTailIndices(vector)) {
      final int differing = index - 5;
      final PersistentRelaxedVector<Object> other =
          withHeadTreeAndTail(i -> new Marked(i == differing ? -1_000 : i, counters));
      other.hashCode();
      counters.equalities = 0;
      assertFalse(vector.equals(other));
      assertEquals(
          "element equals calls for vectors that differ at " + index, 0, counters.equalities);
    }
    final PersistentRelaxedVector<Object> zero =
        withListHashCodeZero(vector, 0, vector.length, value -> new Marked(value, counters));
    assertEquals(0, zero.hashCode());
    assertTrue("caches the hash code 0", zero.hasCachedHashCode());
    counters.equalities = 0;
    assertFalse(vector.equals(zero));
    assertFalse(zero.equals(vector));
    assertEquals(
        "element equals calls against a vector with the hash code 0", 0, counters.equalities);
  }

  @Test
  public void equalsComparesElementsUnlessBothHashCodesAreCached() {
    final Counters counters = new Counters();
    final PersistentRelaxedVector<Object> hashed =
        withHeadTreeAndTail(i -> new Marked(i, counters));
    hashed.hashCode();
    final PersistentRelaxedVector<Object> equal = withHeadTreeAndTail(i -> new Marked(i, counters));
    assertFalse(equal.hasCachedHashCode());
    assertTrue(
        "a vector with a cached hash code equals an equal one without", hashed.equals(equal));
    assertTrue(
        "a vector without a cached hash code equals an equal one with", equal.equals(hashed));
    equal.hashCode();
    assertTrue("vectors with equal cached hash codes are equal", hashed.equals(equal));

    final PersistentRelaxedVector<Object> zero =
        withListHashCodeZero(hashed, 0, hashed.length, value -> new Marked(value, counters));
    final PersistentRelaxedVector<Object> equalZero =
        withListHashCodeZero(equal, 0, equal.length, value -> new Marked(value, counters));
    assertEquals(0, zero.hashCode());
    assertEquals(0, equalZero.hashCode());
    assertTrue(
        "both vectors cached the hash code 0",
        zero.hasCachedHashCode() && equalZero.hasCachedHashCode());
    assertTrue("vectors with the cached hash code 0 are equal", zero.equals(equalZero));
    assertTrue("vectors with the cached hash code 0 are equal, reversed", equalZero.equals(zero));
  }

  @Test
  public void equalsComparesElementsOfDifferentVectorsWithEqualCachedHashCodes() {
    final Vector.Immutable<Integer> small = Vector.Immutable.of(0).pushBack(31);
    final Vector.Immutable<Integer> otherSmall = Vector.Immutable.of(1).pushBack(0);
    assertEquals(small.hashCode(), otherSmall.hashCode());
    assertFalse("vectors without a tree", small.equals(otherSmall));

    final Counters counters = new Counters();
    final PersistentRelaxedVector<Object> vector =
        withHeadTreeAndTail(i -> new Marked(i, counters));
    final int index = vector.length / 2;
    final PersistentRelaxedVector<Object> other =
        (PersistentRelaxedVector<Object>)
            vector
                .update(index, new Marked(index - 5 + 1, counters))
                .update(index + 1, new Marked(index - 5 + 1 - 31, counters));
    assertEquals(vector.hashCode(), other.hashCode());
    assertTrue(
        "both vectors cached their hash codes",
        vector.hasCachedHashCode() && other.hasCachedHashCode());
    assertFalse("vectors with a tree", vector.equals(other));
  }

  @Test
  public void hashCodeOfASelfConcatenatedVectorHashesEachSharedSubtreeOnce() {
    final Counters counters = new Counters();
    Vector.Immutable<Object> vector = Vector.Immutable.of();
    for (int i = 0; i < 1024; i++) {
      vector = vector.pushBack(new Marked(i, counters));
    }
    for (int start = 0; start < 1024; start += 32) {
      vector =
          withListHashCodeZero(
              (PersistentRelaxedVector<Object>) vector,
              start,
              start + 32,
              value -> new Marked(value, counters));
    }
    int expected = new ArrayList<>(vector).hashCode();
    int power = 1;
    for (int i = 0; i < 1024; i++) {
      power *= 31;
    }
    for (int round = 0; round < 15; round++) {
      vector = vector.concatenate(vector);
      expected = expected * power + expected - power;
      power *= power;
    }
    assertEquals(1 << 25, vector.size());
    counters.hashCodes = 0;
    assertEquals(expected, vector.hashCode());
    assertTrue("element hashCode calls: " + counters.hashCodes, counters.hashCodes < 1 << 16);
    Object node = ((PersistentRelaxedVector<Object>) vector).root;
    while (node instanceof InnerVectorNode) {
      node = ((InnerVectorNode<?>) node).content[0];
    }
    assertFalse(
        "caches the hash code 0 of the first leaf",
        ((ContentVectorNode<?>) node).hasCachedHashCode());
  }

  private static Map<AbstractVectorNode<?>, Object[]> contentsOfNodes(AbstractVectorNode<?> root) {
    final Map<AbstractVectorNode<?>, Object[]> contents = new IdentityHashMap<>();
    final List<AbstractVectorNode<?>> pending = new ArrayList<>(List.of(root));
    while (!pending.isEmpty()) {
      final AbstractVectorNode<?> node = pending.remove(pending.size() - 1);
      if (contents.containsKey(node)) {
        continue;
      }
      if (node instanceof InnerVectorNode) {
        final AbstractVectorNode<?>[] children = ((InnerVectorNode<?>) node).content;
        contents.put(node, children.clone());
        pending.addAll(List.of(children));
      } else {
        contents.put(node, ((ContentVectorNode<?>) node).content.clone());
      }
    }
    return contents;
  }

  private static Object[] currentContent(AbstractVectorNode<?> node) {
    return node instanceof InnerVectorNode
        ? ((InnerVectorNode<?>) node).content
        : ((ContentVectorNode<?>) node).content;
  }

  @Test
  public void buildersDoNotWriteTheNodesOfAFrozenVectorInPlace() {
    final Vector.Transient<Object> builder = Vector.Transient.of();
    final List<Object> oracle = new ArrayList<>();
    for (int i = 0; i < 40_000; i++) {
      builder.pushBack(i);
      oracle.add(i);
    }
    for (int i = 1; i <= 100; i++) {
      builder.pushFront(-i);
      oracle.add(0, -i);
    }
    builder.insertAt(20_000, -1);
    oracle.add(20_000, -1);
    builder.delete(10_000);
    oracle.remove(10_000);
    builder.update(30_000, -2);
    oracle.set(30_000, -2);
    final PersistentRelaxedVector<Object> frozen =
        (PersistentRelaxedVector<Object>) builder.freeze();
    final int expected = oracle.hashCode();
    assertEquals(expected, frozen.hashCode());
    assertTrue("caches the hash code of the frozen vector", frozen.hasCachedHashCode());
    final Map<AbstractVectorNode<?>, Object[]> contents = contentsOfNodes(frozen.root);
    assertThrows(IllegalStateException.class, () -> builder.update(30_000, -3));

    final TransientRelaxedVector<Object> reopened =
        (TransientRelaxedVector<Object>) frozen.asTransient();
    final List<Object> reopenedOracle = new ArrayList<>(oracle);
    Map<AbstractVectorNode<?>, Object[]> reopenedContents = Map.of();
    for (int round = 0; round < 2; round++) {
      reopenedContents = contentsOfNodes(reopened.peekRoot());
      reopenedContents.keySet().removeAll(contents.keySet());
      for (int i = 0; i < reopenedOracle.size(); i += 97) {
        reopened.update(i, -i - round);
        reopenedOracle.set(i, -i - round);
      }
      for (int i = 0; i < 100; i++) {
        reopened.pushBack(i);
        reopenedOracle.add(i);
        reopened.pushFront(i);
        reopenedOracle.add(0, i);
      }
      reopened.insertAt(15_000, -4);
      reopenedOracle.add(15_000, -4);
      reopened.delete(25_000);
      reopenedOracle.remove(25_000);
    }
    for (Map.Entry<AbstractVectorNode<?>, Object[]> entry : contents.entrySet()) {
      assertArrayEquals(
          "content of a node of the frozen vector",
          entry.getValue(),
          currentContent(entry.getKey()));
    }
    final long writtenInPlace =
        reopenedContents.entrySet().stream()
            .filter(entry -> !Arrays.equals(entry.getValue(), currentContent(entry.getKey())))
            .count();
    assertTrue(
        "nodes of the reopened builder written in place: " + writtenInPlace, writtenInPlace > 0);
    assertEquals(expected, frozen.hashCode());
    assertEquals(expected, new ArrayList<>(frozen).hashCode());
    assertEquals(reopenedOracle.hashCode(), reopened.hashCode());
    assertEquals(reopenedOracle.hashCode(), reopened.freeze().hashCode());
  }

  @Test
  public void builderHashCodeReflectsInPlaceWrites() {
    final TransientRelaxedVector<Object> builder =
        (TransientRelaxedVector<Object>) Vector.Transient.<Object>of();
    final List<Object> oracle = new ArrayList<>();
    for (int i = 0; i < 2_000; i++) {
      builder.pushBack(i);
      oracle.add(i);
    }
    for (int i = 1; i <= 50; i++) {
      builder.pushFront(-i);
      oracle.add(0, -i);
    }
    assertEquals(oracle.hashCode(), builder.hashCode());
    builder.update(1_000, -1);
    oracle.set(1_000, -1);
    assertEquals(oracle.hashCode(), builder.hashCode());
    builder.insertAt(500, -2);
    oracle.add(500, -2);
    assertEquals(oracle.hashCode(), builder.hashCode());
    final AbstractVectorNode<Object> rootAfterInsert = builder.peekRoot();
    builder.update(1_500, -3);
    oracle.set(1_500, -3);
    assertSame(
        "update(1500) writes below the root that insertAt made",
        rootAfterInsert,
        builder.peekRoot());
    assertEquals(oracle.hashCode(), builder.hashCode());
    builder.update(501, -4);
    oracle.set(501, -4);
    assertNotSame(
        "update(501) copies the root that insertAt made", rootAfterInsert, builder.peekRoot());
    assertEquals(oracle.hashCode(), builder.hashCode());
    assertEquals(oracle.hashCode(), builder.freeze().hashCode());
  }

  @Test
  public void stableHashCodeIsDecidedByTheExactClassOrTheMarker() {
    final List<Class<?>> stable =
        new ArrayList<>(
            List.of(
                Object.class,
                IdentityHashed.class,
                int[].class,
                Object[].class,
                Suit.class,
                Suit.HEARTS.getClass(),
                Marked.class,
                MarkedSubclass.class,
                String.class,
                Integer.class,
                BigDecimal.class,
                ZonedDateTime.class));
    stable.add(PersistentTrieSet.of(1).getClass());
    for (Class<?> type : stable) {
      assertTrue(type.getName(), StableHashCodes.hasStableHashCode(type));
      assertFalse(type.getName(), StableHashCodes.isDecidedPerInstance(type));
    }
    final List<Class<?>> perInstance =
        List.of(PersistentRelaxedVector.class, PersistentTrieMap.of(1, 1).getClass());
    for (Class<?> type : perInstance) {
      assertFalse(type.getName(), StableHashCodes.hasStableHashCode(type));
      assertTrue(type.getName(), StableHashCodes.isDecidedPerInstance(type));
    }
    final List<Class<?>> unstable =
        new ArrayList<>(
            List.of(
                ArrayList.class,
                Mutable.class,
                MutableDecimal.class,
                EqualsWithoutHashCode.class,
                Optional.class));
    unstable.add(PersistentTrieSet.transientOf().getClass());
    unstable.add(PersistentTrieMap.transientOf().getClass());
    unstable.add(PersistentTrieSetMultimap.of().getClass());
    unstable.add(PersistentTrieSetMultimap.transientOf().getClass());
    unstable.add(PersistentBidirectionalTrieSetMultimap.of().getClass());
    unstable.add(Vector.Transient.of().getClass());
    for (Class<?> type : unstable) {
      assertFalse(type.getName(), StableHashCodes.hasStableHashCode(type));
      assertFalse(type.getName(), StableHashCodes.isDecidedPerInstance(type));
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  public void capsuleClassesOfTheStableSetKeepTheirHashCodeWhenAMemberChanges()
      throws ReflectiveOperationException {
    final Field field = StableHashCodes.class.getDeclaredField("STABLE_VALUE_CLASSES");
    field.setAccessible(true);
    final List<Class<?>> checked = new ArrayList<>();
    for (Class<?> type : (java.util.Set<Class<?>>) field.get(null)) {
      if (!type.getPackageName().startsWith("io.usethesource.capsule")) {
        continue;
      }
      final Mutable member = new Mutable(1);
      final Object empty = type.getMethod("of").invoke(null);
      final Object container;
      if (empty instanceof Set.Immutable) {
        container = ((Set.Immutable<Object>) empty).__insert(member);
      } else {
        throw new AssertionError(
            "no container case for " + type.getName() + " of STABLE_VALUE_CLASSES");
      }
      assertSame(type, container.getClass());
      final int before = container.hashCode();
      member.value = 2;
      assertEquals(
          type.getName()
              + " is in STABLE_VALUE_CLASSES, but its hash code changed"
              + " with a member",
          before,
          container.hashCode());
      checked.add(type);
    }
    assertTrue(
        checked.toString(),
        checked.contains(PersistentTrieSet.class));
  }
}
