/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import static io.usethesource.capsule.SerializationStreams.deserialize;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.core.PersistentBidirectionalTrieSetMultimap;
import io.usethesource.capsule.core.PersistentTrieMap;
import io.usethesource.capsule.core.PersistentTrieSet;
import io.usethesource.capsule.core.PersistentTrieSetMultimap;
import io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableMap;
import io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableSet;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.DayOfWeek;
import java.time.Month;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.TreeSet;
import org.junit.Test;

/**
 * Reads the streams in {@code serialized-format-1/}. Later releases must read the streams of sets,
 * maps and the specialised forms. Multimaps and relations have an experimental serialized form, so
 * their streams check the current form and change with it.
 */
public class Format1SerializedFormTest {

  private static final String DIRECTORY = "serialized-format-1/";

  private static final Object NOTHING = null;

  private static final class Sample {
    final String file;
    final int bytes;
    final String sha256;
    final String readClass;

    Sample(String[] columns) {
      this.file = columns[0];
      this.bytes = Integer.parseInt(columns[1]);
      this.sha256 = columns[2];
      this.readClass = columns[3];
    }
  }

  private static List<Sample> samples() throws IOException {
    final List<Sample> samples = new ArrayList<>();
    for (String line : new String(resource("MANIFEST.tsv"), StandardCharsets.UTF_8).split("\n")) {
      if (!line.isEmpty() && !line.startsWith("#")) {
        samples.add(new Sample(line.split("\t")));
      }
    }
    return samples;
  }

  private static byte[] resource(String name) throws IOException {
    try (InputStream in = Format1SerializedFormTest.class.getResourceAsStream(DIRECTORY + name)) {
      assertNotNull("resource " + DIRECTORY + name, in);
      return in.readAllBytes();
    }
  }

  private static java.util.Map<String, Object> contents() {
    final java.util.Map<String, Object> contents = new LinkedHashMap<>();

    contents.put("set-empty.ser", PersistentTrieSet.of());
    contents.put("set-1.ser", PersistentTrieSet.of(42));
    contents.put("set-3.ser", PersistentTrieSet.of("a", "b", "c"));
    final Set.Transient<Object> integers = PersistentTrieSet.transientOf();
    for (int i = 0; i < 100; i++) {
      integers.__insert(i);
    }
    contents.put("set-100.ser", integers.freeze());
    contents.put("set-collision.ser",
        PersistentTrieSet.of("Aa", "BB", "AaAa", "AaBB", "BBAa", "BBBB", "x", "y", "z"));
    contents.put("set-enum.ser", PersistentTrieSet.of((Object[]) DayOfWeek.values()));
    contents.put("set-null.ser", PersistentTrieSet.of(NOTHING, 0, ""));

    contents.put("map-empty.ser", PersistentTrieMap.of());
    contents.put("map-1.ser", PersistentTrieMap.of(1, "one"));
    final Map.Transient<Object, Object> negated = PersistentTrieMap.transientOf();
    for (int i = 0; i < 100; i++) {
      negated.__put(i, -i);
    }
    contents.put("map-100.ser", negated.freeze());
    contents.put("map-collision.ser", PersistentTrieMap.of("Aa", 0, "BB", 1, "AaAa", 2,
        "AaBB", 3, "BBAa", 4, "BBBB", 5, "x", 6, "y", 7, "z", 8));
    final Map.Transient<Object, Object> dayNumbers = PersistentTrieMap.transientOf();
    for (DayOfWeek day : DayOfWeek.values()) {
      dayNumbers.__put(day, day.getValue());
    }
    contents.put("map-enum.ser", dayNumbers.freeze());
    contents.put("map-of-sets.ser", PersistentTrieMap.of(1, PersistentTrieSet.of(1), 2,
        PersistentTrieSet.of(1, 2), 3, AbstractSpecialisedImmutableSet.setOf(1, 2, 3)));
    contents.put("map-null.ser",
        PersistentTrieMap.of(NOTHING, "null key").__put(0, NOTHING).__put(1, "one"));

    contents.put("multimap-empty.ser", PersistentTrieSetMultimap.of());
    contents.put("multimap-1.ser", multimap(1, "a"));
    contents.put("multimap-1key-3values.ser", multimap(1, "a", 1, "b", 1, "c"));
    final SetMultimap.Transient<Object, Object> residues = PersistentTrieSetMultimap.transientOf();
    for (int i = 0; i < 100; i++) {
      residues.__insert(i % 30, i);
    }
    contents.put("multimap-100.ser", residues.freeze());
    contents.put("multimap-collision.ser",
        multimap("Aa", 1, "BB", 2, "BB", 3, "x", 4, "AaAa", 5, "BBBB", 6, "AaBB", 7));
    final SetMultimap.Transient<Object, Object> signedDays =
        PersistentTrieSetMultimap.transientOf();
    for (DayOfWeek day : DayOfWeek.values()) {
      signedDays.__insert(day, day.getValue());
      signedDays.__insert(day, -day.getValue());
    }
    contents.put("multimap-enum.ser", signedDays.freeze());
    contents.put("multimap-null.ser", multimap(NOTHING, "a", 1, NOTHING, 2, NOTHING, 2, "b"));

    contents.put("relation-empty.ser", PersistentBidirectionalTrieSetMultimap.of());
    contents.put("relation-3.ser", relation(1, "a", 1, "b", 2, "a"));
    final BinaryRelation.Transient<Object, Object> dayMonths =
        PersistentBidirectionalTrieSetMultimap.transientOf();
    for (DayOfWeek day : DayOfWeek.values()) {
      dayMonths.__insert(day, Month.of(day.getValue()));
      dayMonths.__insert(day, Month.of(day.getValue() + 5));
    }
    contents.put("relation-enum.ser", dayMonths.freeze());
    contents.put("relation-null.ser", relation(NOTHING, "a", 1, NOTHING, NOTHING, NOTHING));

    contents.put("specialised-set-0.ser", AbstractSpecialisedImmutableSet.setOf());
    contents.put("specialised-set-1.ser", AbstractSpecialisedImmutableSet.setOf(1));
    contents.put("specialised-set-1-null.ser",
        AbstractSpecialisedImmutableSet.setOf((Object) null));
    contents.put("specialised-set-2-null.ser", AbstractSpecialisedImmutableSet.setOf(1, null));
    contents.put("specialised-set-3.ser", AbstractSpecialisedImmutableSet.setOf("a", "b", "c"));
    contents.put("specialised-set-5.ser", AbstractSpecialisedImmutableSet.setOf(1, 2, 3, 4, 5));
    contents.put("specialised-map-0.ser", AbstractSpecialisedImmutableMap.mapOf());
    contents.put("specialised-map-1.ser", AbstractSpecialisedImmutableMap.mapOf(1, "a"));
    contents.put("specialised-map-2-null.ser",
        AbstractSpecialisedImmutableMap.mapOf(1, null, null, "b"));
    contents.put("specialised-map-5.ser",
        AbstractSpecialisedImmutableMap.mapOf(1, "a", 2, "b", 3, "c", 4, "d", 5, "e"));
    return contents;
  }

  private static SetMultimap.Immutable<Object, Object> multimap(Object... pairs) {
    final SetMultimap.Transient<Object, Object> builder = PersistentTrieSetMultimap.transientOf();
    for (int i = 0; i < pairs.length; i += 2) {
      builder.__insert(pairs[i], pairs[i + 1]);
    }
    return builder.freeze();
  }

  private static BinaryRelation.Immutable<Object, Object> relation(Object... pairs) {
    final BinaryRelation.Transient<Object, Object> builder =
        PersistentBidirectionalTrieSetMultimap.transientOf();
    for (int i = 0; i < pairs.length; i += 2) {
      builder.__insert(pairs[i], pairs[i + 1]);
    }
    return builder.freeze();
  }

  private static List<java.util.Map.Entry<?, ?>> entries(Map.Immutable<?, ?> map) {
    final List<java.util.Map.Entry<?, ?>> entries = new ArrayList<>();
    map.entryIterator().forEachRemaining(entries::add);
    return entries;
  }

  @Test
  public void samplesAreTheStreamsOfFormat1AndEachHasAnExpectation() throws Exception {
    final java.util.Set<String> listed = new TreeSet<>();
    final MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
    for (Sample sample : samples()) {
      listed.add(sample.file);
      final byte[] bytes = resource(sample.file);
      assertEquals(sample.file + " length", sample.bytes, bytes.length);
      final StringBuilder hex = new StringBuilder();
      for (byte b : sha256.digest(bytes)) {
        hex.append(String.format("%02x", b));
      }
      assertEquals(sample.file + " SHA-256", sample.sha256, hex.toString());
    }
    assertEquals("samples in the manifest", new TreeSet<>(contents().keySet()), listed);
  }

  @Test
  public void streamsOfFormat1ReadBackToTheirContent() throws Exception {
    final java.util.Map<String, Object> contents = contents();
    for (Sample sample : samples()) {
      final String file = sample.file;
      final Object expected = contents.get(file);
      final Object read = deserialize(resource(file));
      assertEquals(file + " class", sample.readClass, read.getClass().getName());
      assertEquals(file + " class of the expected content", sample.readClass,
          expected.getClass().getName());
      if (read instanceof AbstractSpecialisedImmutableSet) {
        assertEquals(file, new ArrayList<>((Set.Immutable<?>) expected),
            new ArrayList<>((Set.Immutable<?>) read));
        continue;
      }
      if (read instanceof AbstractSpecialisedImmutableMap) {
        assertEquals(file, entries((Map.Immutable<?, ?>) expected),
            entries((Map.Immutable<?, ?>) read));
        continue;
      }
      assertEquals(file, expected, read);
      if (read instanceof Set.Immutable) {
        final Set.Immutable<Object> set = (Set.Immutable<Object>) read;
        assertEquals(file + " size", ((Set.Immutable<?>) expected).size(), set.size());
        for (Object element : (Set.Immutable<?>) expected) {
          assertTrue(file + " contains " + element, set.contains(element));
        }
      } else if (read instanceof Map.Immutable) {
        final Map.Immutable<Object, Object> map = (Map.Immutable<Object, Object>) read;
        final Map.Immutable<Object, Object> expectedMap = (Map.Immutable<Object, Object>) expected;
        assertEquals(file + " size", expectedMap.size(), map.size());
        for (java.util.Map.Entry<Object, Object> entry : expectedMap.entrySet()) {
          assertTrue(file + " contains the key " + entry.getKey(),
              map.containsKey(entry.getKey()));
          assertEquals(file + " value of " + entry.getKey(), entry.getValue(),
              map.get(entry.getKey()));
          if (entry.getValue() != null) {
            assertEquals(file + " class of the value of " + entry.getKey(),
                entry.getValue().getClass(), map.get(entry.getKey()).getClass());
          }
        }
      } else {
        final SetMultimap.Immutable<Object, Object> multimap =
            (SetMultimap.Immutable<Object, Object>) read;
        final SetMultimap.Immutable<Object, Object> expectedMultimap =
            (SetMultimap.Immutable<Object, Object>) expected;
        assertEquals(file + " size", expectedMultimap.size(), multimap.size());
        assertEquals(file + " key count", expectedMultimap.sizeDistinct(),
            multimap.sizeDistinct());
        for (java.util.Map.Entry<Object, Object> entry : expectedMultimap.entrySet()) {
          assertTrue(file + " contains " + entry,
              multimap.containsEntry(entry.getKey(), entry.getValue()));
        }
        if (read instanceof BinaryRelation.Immutable) {
          final BinaryRelation.Immutable<Object, Object> inverse =
              ((BinaryRelation.Immutable<Object, Object>) read).inverse();
          for (java.util.Map.Entry<Object, Object> entry : expectedMultimap.entrySet()) {
            assertTrue(file + " inverse contains " + entry,
                inverse.containsEntry(entry.getValue(), entry.getKey()));
          }
        }
      }
    }
  }
}
