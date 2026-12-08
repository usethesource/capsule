/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import static io.usethesource.capsule.SerializationStreams.deserialize;
import static io.usethesource.capsule.SerializationStreams.deserializeRecordingClasses;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.core.trie.ImmutablePayloadTuple;
import io.usethesource.capsule.util.collection.AbstractSpecialisedImmutableMap;
import java.io.IOException;
import java.io.InputStream;
import java.io.InvalidClassException;
import java.io.InvalidObjectException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import org.junit.Test;

public class ReleasedSerializedFormTest {

  private static final String DIRECTORY = "serialized-0.7.2/";

  private static final class Sample {
    final String file;
    final int bytes;
    final String sha256;
    final String topLevelClass;

    Sample(String[] columns) {
      this.file = columns[0];
      this.bytes = Integer.parseInt(columns[1]);
      this.sha256 = columns[2];
      this.topLevelClass = columns[3];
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
    try (InputStream in = ReleasedSerializedFormTest.class.getResourceAsStream(DIRECTORY + name)) {
      assertNotNull("resource " + DIRECTORY + name, in);
      return in.readAllBytes();
    }
  }

  private static Map<String, String> rejectedCollections() {
    final Map<String, String> expected = new LinkedHashMap<>();
    for (String file : new String[]{"set-empty", "set-1", "set-2", "set-collision", "set-enum"}) {
      expected.put(file + ".ser", "io.usethesource.capsule.core.PersistentTrieSet");
    }
    for (String file : new String[]{"map-empty", "map-1", "map-collision", "map-enum",
        "map-versions"}) {
      expected.put(file + ".ser", "io.usethesource.capsule.core.PersistentTrieMap");
    }
    for (String file : new String[]{"multimap-empty", "multimap-1", "multimap-1key-3values",
        "multimap-1key-10values", "multimap-collision", "multimap-enum"}) {
      expected.put(file + ".ser", "io.usethesource.capsule.core.PersistentTrieSetMultimap");
    }
    for (String file : new String[]{"relation-empty", "relation-3"}) {
      expected.put(file + ".ser",
          "io.usethesource.capsule.core.PersistentBidirectionalTrieSetMultimap");
    }
    for (int arity : new int[]{0, 1, 3, 5}) {
      expected.put("specialised-set-" + arity + ".ser",
          "io.usethesource.capsule.util.collection.Set" + arity);
    }
    for (int arity : new int[]{0, 2, 5}) {
      expected.put("specialised-map-" + arity + ".ser",
          "io.usethesource.capsule.util.collection.Map" + arity);
    }
    return expected;
  }

  @Test
  public void samplesAreTheStreamsThatRelease072WroteAndEachHasAnExpectation() throws Exception {
    final List<Sample> samples = samples();
    final java.util.Set<String> listed = new TreeSet<>();
    for (Sample sample : samples) {
      listed.add(sample.file);
    }
    final java.util.Set<String> expected = new TreeSet<>(rejectedCollections().keySet());
    expected.addAll(java.util.Set.of("multimap-transient-frozen.ser", "node-only-set.ser",
        "specialised-entry.ser", "payload-tuple.ser"));
    assertEquals("samples in the manifest", expected, listed);
    final MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
    for (Sample sample : samples) {
      final byte[] bytes = resource(sample.file);
      assertEquals(sample.file + " length", sample.bytes, bytes.length);
      final StringBuilder hex = new StringBuilder();
      for (byte b : sha256.digest(bytes)) {
        hex.append(String.format("%02x", b));
      }
      assertEquals(sample.file + " SHA-256", sample.sha256, hex.toString());
    }
  }

  @Test
  public void collectionStreamsOfRelease072AreRejectedWithTheReleaseMessage() throws Exception {
    final Map<String, String> expected = rejectedCollections();
    final List<Sample> rejected = new ArrayList<>();
    for (Sample sample : samples()) {
      if (expected.containsKey(sample.file)) {
        rejected.add(sample);
      }
    }
    assertEquals("collection streams in the manifest", expected.size(), rejected.size());
    for (Sample sample : rejected) {
      final String file = sample.file;
      final byte[] bytes = resource(file);
      final java.util.Set<String> names = new TreeSet<>();
      final InvalidObjectException e = assertThrows(file, InvalidObjectException.class,
          () -> deserializeRecordingClasses(bytes, names));
      assertEquals(file + " message", "This release cannot read a stream that names the class "
          + expected.get(file) + ". A prior release wrote this stream. Deserialize it with the "
          + "release that serialized it, then write its content as a java.util collection.",
          e.getMessage());
      assertTrue(file + " resolves its top-level class", names.contains(sample.topLevelClass));
      for (String name : names) {
        assertFalse(file + " resolves the node class " + name, name.contains("Node"));
      }
    }
  }

  @Test
  public void streamsOfRelease072ThatNameATransientOrANodeAreRejectedByTheJdk()
      throws Exception {
    final Map<String, String> expected = new LinkedHashMap<>();
    expected.put("multimap-transient-frozen.ser",
        "io.usethesource.capsule.core.PersistentTrieSetMultimap$TransientTrieSetMultimap");
    expected.put("node-only-set.ser",
        "io.usethesource.capsule.core.PersistentTrieSet$BitmapIndexedSetNode");
    for (Map.Entry<String, String> entry : expected.entrySet()) {
      final byte[] bytes = resource(entry.getKey());
      final InvalidClassException e = assertThrows(entry.getKey(), InvalidClassException.class,
          () -> deserialize(bytes));
      assertEquals(entry.getKey() + " message",
          entry.getValue() + "; class invalid for deserialization", e.getMessage());
    }
  }

  @Test
  public void entryAndTupleStreamsOfRelease072StillRead() throws Exception {
    assertEquals("specialised-entry.ser", AbstractSpecialisedImmutableMap.entryOf(1, "a"),
        deserialize(resource("specialised-entry.ser")));
    assertEquals("payload-tuple.ser", ImmutablePayloadTuple.of(7, "seven"),
        deserialize(resource("payload-tuple.ser")));
  }
}
