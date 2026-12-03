/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.core;

import static java.io.ObjectStreamConstants.SC_SERIALIZABLE;
import static java.io.ObjectStreamConstants.SC_WRITE_METHOD;
import static java.io.ObjectStreamConstants.STREAM_MAGIC;
import static java.io.ObjectStreamConstants.STREAM_VERSION;
import static java.io.ObjectStreamConstants.TC_BLOCKDATA;
import static java.io.ObjectStreamConstants.TC_CLASSDESC;
import static java.io.ObjectStreamConstants.TC_ENDBLOCKDATA;
import static java.io.ObjectStreamConstants.TC_NULL;
import static java.io.ObjectStreamConstants.TC_OBJECT;
import static java.io.ObjectStreamConstants.TC_STRING;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.Vector;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InvalidObjectException;
import java.io.NotSerializableException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.io.ObjectStreamException;
import java.io.ObjectStreamField;
import java.io.Serializable;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.Test;

public class PersistentRelaxedVectorSerializationTest {

  private static final int WIDTH = PersistentRelaxedVector.BIT_COUNT_OF_INDEX;

  private static final String PROXY =
      "io.usethesource.capsule.core.PersistentRelaxedVector$SerializationProxy";

  private static final class IdentityHashed implements Serializable {
    private static final long serialVersionUID = 1L;
  }

  private static final class ForgedVector implements Serializable {
    private static final long serialVersionUID = 1L;
    final Object[] head = {};
    final PersistentRelaxedVector.AbstractVectorNode<?> root = null;
    final int shift = 0;
    final int length = 3;
    final Object[] tail = {};
  }

  private static final class Holder implements Serializable {
    private static final long serialVersionUID = 1L;
    Vector.Immutable<?> vector;
  }

  private static final class Shape {
    final String name;
    final PersistentRelaxedVector<Integer> vector;
    final List<Integer> expected;

    Shape(String name, Vector.Immutable<Integer> vector, List<Integer> expected) {
      this.name = name;
      this.vector = (PersistentRelaxedVector<Integer>) vector;
      this.expected = expected;
    }
  }

  private static final class StoredStream {
    final String name;
    final List<?> expected;
    final int length;
    final String sha256;

    StoredStream(String name, List<?> expected, int length, String sha256) {
      this.name = name;
      this.expected = expected;
      this.length = length;
      this.sha256 = sha256;
    }
  }

  private static List<Shape> shapes() {
    final List<Shape> shapes = new ArrayList<>();
    shapes.add(new Shape("1 element", Vector.Immutable.of(7), List.of(7)));

    final Shape headOnly = pushFront("head only", WIDTH);
    assertEquals("head of the head-only fixture", WIDTH, headOnly.vector.head.length);
    assertEquals("tail of the head-only fixture", 0, headOnly.vector.tail.length);
    shapes.add(headOnly);

    final Shape tailOnly = pushBack("tail only", WIDTH);
    assertEquals("head of the tail-only fixture", 0, tailOnly.vector.head.length);
    assertEquals("tail of the tail-only fixture", WIDTH, tailOnly.vector.tail.length);
    shapes.add(tailOnly);

    shapes.add(pushBack("pushBack-built", 3 * WIDTH * WIDTH + 5));
    shapes.add(pushFront("pushFront-built", 3 * WIDTH * WIDTH + 5));

    Vector.Immutable<Integer> concatenated = Vector.Immutable.of();
    final List<Integer> concatenatedExpected = new ArrayList<>();
    for (int k = 1; k <= 40; k++) {
      final Shape piece = pushBack("piece", (k * 37) % 101 + 1);
      concatenated = concatenated.concatenate(piece.vector);
      concatenatedExpected.addAll(piece.expected);
    }
    // Small chunks can be absorbed into a dense run. Join a partial seam
    // with an independent tree to exercise a nonuniform interior as well.
    final Shape larger = pushBack("larger piece", 40 * WIDTH + 1);
    concatenated = concatenated.concatenate(larger.vector);
    concatenatedExpected.addAll(larger.expected);
    final Shape concatenation =
        new Shape("concatenation-built", concatenated, concatenatedExpected);
    assertTrue(
        "the concatenation-built fixture has no relaxed node",
        relaxedNodes(concatenation.vector.root) > 0);
    shapes.add(concatenation);

    final Shape inserted = pushBack("relaxed after random inserts", 4 * WIDTH * WIDTH);
    Vector.Immutable<Integer> insertedVector = inserted.vector;
    final List<Integer> insertedExpected = new ArrayList<>(inserted.expected);
    final Random random = new Random(42);
    for (int i = 0; i < 500; i++) {
      final int index = random.nextInt(insertedExpected.size() + 1);
      insertedVector = insertedVector.insertAt(index, -i);
      insertedExpected.add(index, -i);
    }
    final Shape relaxed =
        new Shape("relaxed after random inserts", insertedVector, insertedExpected);
    assertTrue(
        "the random-insert fixture has no relaxed node", relaxedNodes(relaxed.vector.root) > 0);
    shapes.add(relaxed);

    final Vector.Transient<Integer> builder = Vector.Transient.of();
    final List<Integer> large = new ArrayList<>();
    for (int i = 0; i < 1 << 20; i++) {
      builder.pushBack(i);
      large.add(i);
    }
    shapes.add(new Shape("2^20", builder.freeze(), large));
    return shapes;
  }

  private static Shape pushBack(String name, int size) {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final List<Integer> expected = new ArrayList<>();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
      expected.add(i);
    }
    return new Shape(name, vector, expected);
  }

  private static Shape pushFront(String name, int size) {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final List<Integer> expected = new ArrayList<>();
    for (int i = 0; i < size; i++) {
      vector = vector.pushFront(i);
      expected.add(i);
    }
    Collections.reverse(expected);
    return new Shape(name, vector, expected);
  }

  private static List<StoredStream> storedStreamsOfFormatVersion1() {
    final List<Integer> withNulls = integers(0, 99);
    for (int i = 0; i < withNulls.size(); i += 7) {
      withNulls.set(i, null);
    }
    final List<Object> mixed =
        Arrays.asList(
            1,
            2L,
            3.5,
            'c',
            true,
            (byte) 4,
            (short) 5,
            "text",
            null,
            new BigInteger("123456789012345678901234567890"),
            new ArrayList<>(List.of("x")),
            Vector.Immutable.of("a", "b", "c"),
            Vector.Immutable.of(),
            TimeUnit.SECONDS,
            LocalDate.of(2026, 12, 8),
            "text",
            Vector.Immutable.of("a", "b", "c"));
    return List.of(
        new StoredStream(
            "empty",
            List.of(),
            103,
            "694d90422aef30aedb6c0a35f00a6d1f2f458d755df19987ab7f552be0b917c2"),
        new StoredStream(
            "head-and-tail",
            integers(-5, 7),
            290,
            "36c8a49be6756b63cb70fc4618e00a0f5629dd49a69529ba1b7360222a799f57"),
        new StoredStream(
            "dense-tree",
            integers(0, 650),
            6_670,
            "5ebab5d81e305e522a3fac6b58047e9d7b6a4bca844999831052ed14fbac4adf"),
        new StoredStream(
            "relaxed-tree",
            integers(0, 1_226),
            12_430,
            "ef4e6326a0161453b4b119c6f0adeb9b2e932c4e0bcb35ac65ab11e6e669030f"),
        new StoredStream(
            "deep-tree",
            integers(0, 3_000),
            30_170,
            "a25fd51be92005eeae99a8bca37cec131592dd7a65494b7a087774468c405d39"),
        new StoredStream(
            "nulls",
            withNulls,
            1_025,
            "f965e62ddef4245965197e4fd5f3d964d237cdc7e77652e953e33db4fe7f0583"),
        new StoredStream(
            "mixed-types",
            mixed,
            894,
            "ce918968f61b70039191eb6d6958115418fdb15cd2a7fcb0469178772fed2030"));
  }

  private static List<Integer> integers(int from, int to) {
    return IntStream.range(from, to).boxed().collect(Collectors.toCollection(ArrayList::new));
  }

  @Test
  public void serializationRoundTripPreservesEmptySingletonIdentity() throws Exception {
    final Vector.Immutable<Integer> empty = PersistentRelaxedVector.of();
    final byte[] wire = serialize(empty);
    assertSame(
        "Deserialized empty vector must be the canonical singleton", empty, deserialize(wire));
  }

  @Test
  public void serializationRoundTripOfEveryShape() throws Exception {
    for (Shape shape : shapes()) {
      final PersistentRelaxedVector<Integer> copy = deserialize(serialize(shape.vector));
      assertEquals(shape.name, shape.expected, new ArrayList<>(copy));
      assertEquals(shape.name + " size", shape.expected.size(), copy.size());
      assertEquals(shape.name + " hash code", shape.expected.hashCode(), copy.hashCode());
      assertEquals(shape.name + " equals the original", shape.vector, copy);
      assertValid(shape.name, copy);
    }
  }

  @Test
  public void serializationRoundTripAcrossSpineDepths() throws Exception {
    for (int size : new int[] {0, 1, 31, 32, 33, 1024, 1025, 32_768, 100_000}) {
      Vector.Immutable<Integer> source = PersistentRelaxedVector.of();
      for (int i = 0; i < size; i++) {
        source = source.pushBack(i);
      }
      final PersistentRelaxedVector<Integer> roundTripped = deserialize(serialize(source));
      assertEquals("size after round-trip at n=" + size, size, roundTripped.size());
      assertEquals("equals after round-trip at n=" + size, source, roundTripped);
      assertEquals(
          "hashCode after round-trip at n=" + size, source.hashCode(), roundTripped.hashCode());
      PersistentRelaxedVectorOccupancy.check(roundTripped);
    }
  }

  @Test
  public void serializationRoundTripKeepsNullElements() throws Exception {
    Vector.Immutable<Integer> vector = Vector.Immutable.of();
    final List<Integer> expected = new ArrayList<>();
    for (int i = 0; i < 3 * WIDTH + 5; i++) {
      final Integer item = i % 7 == 0 ? null : i;
      vector = vector.pushBack(item);
      expected.add(item);
    }
    for (int i = 0; i < WIDTH / 2; i++) {
      final Integer item = i % 3 == 0 ? null : -i;
      vector = vector.pushFront(item);
      expected.add(0, item);
    }
    final List<Vector.Immutable<Integer>> fixtures =
        List.of(vector, Vector.Immutable.of(null), Vector.Immutable.of(null, null, null));
    final List<List<Integer>> expectations =
        List.of(expected, Collections.singletonList(null), Arrays.asList(null, null, null));
    for (int f = 0; f < fixtures.size(); f++) {
      final PersistentRelaxedVector<Integer> copy = deserialize(serialize(fixtures.get(f)));
      final String name = "fixture " + f;
      assertEquals(name, expectations.get(f), new ArrayList<>(copy));
      assertEquals(name + " indexOf(null)", expectations.get(f).indexOf(null), copy.indexOf(null));
      assertEquals(
          name + " lastIndexOf(null)",
          expectations.get(f).lastIndexOf(null),
          copy.lastIndexOf(null));
      assertValid(name, copy);
    }
  }

  @Test
  public void serializationRoundTripOfNestedVectors() throws Exception {
    final Vector.Immutable<Integer> inner = pushBack("inner", 3 * WIDTH + 1).vector;
    final Vector.Immutable<Object> outer =
        Vector.Immutable.<Object>of(
            inner, Vector.Immutable.of(), inner, Vector.Immutable.of("x"), List.of(1, 2));
    final PersistentRelaxedVector<Object> copy = deserialize(serialize(outer));
    assertEquals(outer, copy);
    assertTrue("a nested vector stays a vector", copy.get(0) instanceof PersistentRelaxedVector);
    assertEquals("nested vector", inner, copy.get(0));
    assertSame("two references to one nested vector", copy.get(0), copy.get(2));
    assertSame("a nested empty vector", Vector.Immutable.of(), copy.get(1));
    assertValid("outer", copy);
    assertValid("inner", (Vector.Immutable<?>) copy.get(0));
  }

  @Test
  public void serializationRoundTripOfVersionsInOneStream() throws Exception {
    final Vector.Immutable<Integer> base = pushBack("base", 4 * WIDTH * WIDTH).vector;
    final List<Vector.Immutable<Integer>> versions = new ArrayList<>();
    versions.add(base);
    for (int i = 0; i < 10; i++) {
      versions.add(base.update(i * 397, -i));
    }
    versions.add(base.take(1000));
    versions.add(base.drop(1000));
    versions.add(base.insertAt(1500, -1));
    versions.add(base.concatenate(base));
    final List<Vector.Immutable<Integer>> copies = deserialize(serialize(versions));
    assertEquals(versions.size(), copies.size());
    for (int i = 0; i < versions.size(); i++) {
      assertEquals("version " + i, versions.get(i), copies.get(i));
      assertValid("version " + i, copies.get(i));
    }
  }

  @Test
  public void serializationRoundTripDropsCachedHashCodes() throws Exception {
    Vector.Immutable<Object> vector = PersistentRelaxedVector.of();
    for (int i = 0; i < 2_000; i++) {
      vector = vector.pushBack(new IdentityHashed());
    }
    int prefixHash = 1;
    for (int i = 0; i < 1_999; i++) {
      prefixHash = 31 * prefixHash + vector.get(i).hashCode();
    }
    final Vector.Immutable<Object> zero = vector.update(1_999, -31 * prefixHash);
    assertEquals("hash code of the vector with the hash code 0", 0, zero.hashCode());
    vector.hashCode();
    for (Vector.Immutable<Object> hashed : List.of(vector, zero)) {
      final String name = hashed == zero ? "the vector with the hash code 0" : "the vector";
      assertTrue(
          "caches the hash code of " + name + " before serialization",
          ((PersistentRelaxedVector<Object>) hashed).hasCachedHashCode());
      final PersistentRelaxedVector<Object> roundTripped = deserialize(serialize(hashed));
      assertEquals(name, new ArrayList<>(roundTripped).hashCode(), roundTripped.hashCode());
    }
  }

  @Test
  public void readEveryIndexAfterSerialization() throws Exception {
    final int size = 1_024;
    Vector.Immutable<Integer> vector = PersistentRelaxedVector.of();
    for (int i = 0; i < size; i++) {
      vector = vector.pushBack(i);
    }
    assertEquals(Integer.valueOf(500), vector.get(500));

    final PersistentRelaxedVector<Integer> roundTripped = deserialize(serialize(vector));
    for (int i = 0; i < size; i++) {
      assertEquals("post-deser at " + i, Integer.valueOf(i), roundTripped.get(i));
    }
  }

  @Test
  public void serializedFormNamesNoNodeClass() throws Exception {
    for (Shape shape : shapes()) {
      final byte[] bytes = serialize(shape.vector);
      final String text = new String(bytes, StandardCharsets.ISO_8859_1);
      assertFalse(shape.name + " names a node class", text.contains("VectorNode"));
      assertFalse(shape.name + " names the builder class", text.contains("TransientRelaxedVector"));
      final Set<String> names = new TreeSet<>();
      deserializeRecordingClasses(bytes, names);
      assertEquals(
          shape.name + " classes in the stream",
          Set.of(PROXY, Integer.class.getName(), Number.class.getName()),
          names);
    }
  }

  @Test
  public void vectorClassHasNoSerializedFields() {
    assertEquals(
        "serialized fields of the vector class",
        List.of(),
        Arrays.stream(ObjectStreamClass.lookup(PersistentRelaxedVector.class).getFields())
            .map(ObjectStreamField::getName)
            .collect(Collectors.toList()));
  }

  @Test
  public void serializedFormIsTheFormatVersionTheSizeAndTheElements() throws Exception {
    final byte[] form = streamInTheSerializedForm(1, 3, "a", "b", "c");
    assertArrayEquals(form, serialize(Vector.Immutable.of("a", "b", "c")));
    assertEquals(List.of("a", "b", "c"), new ArrayList<>(deserialize(form)));

    final byte[] emptyForm = streamInTheSerializedForm(1, 0);
    assertArrayEquals(emptyForm, serialize(Vector.Immutable.of()));
    assertSame(Vector.Immutable.of(), deserialize(emptyForm));
  }

  @Test
  public void streamWithAnUnknownFormatVersionIsRejected() throws Exception {
    for (int version : new int[] {Integer.MIN_VALUE, -1, 0, 2}) {
      final byte[] form = streamInTheSerializedForm(version, 3, "a", "b", "c");
      assertThrows(
          "format version " + version, InvalidObjectException.class, () -> deserialize(form));
    }
  }

  @Test
  public void streamWithANegativeSizeIsRejected() throws Exception {
    final byte[] form = streamInTheSerializedForm(1, -1);
    assertThrows(InvalidObjectException.class, () -> deserialize(form));
  }

  @Test
  public void streamWithFewerElementsThanItsSizeIsRejected() throws Exception {
    final byte[] form = streamInTheSerializedForm(1, Integer.MAX_VALUE, "a", "b", "c");
    assertThrows(ObjectStreamException.class, () -> deserialize(form));
  }

  @Test
  public void storedStreamsOfFormatVersion1ReadAsTheirElements() throws Exception {
    final Map<String, Vector.Immutable<?>> copies = new HashMap<>();
    for (StoredStream stream : storedStreamsOfFormatVersion1()) {
      final byte[] bytes = storedBytes(stream.name);
      assertEquals(stream.name + " length", stream.length, bytes.length);
      assertEquals(stream.name + " SHA-256", stream.sha256, sha256(bytes));
      final Object copy;
      try {
        copy = deserialize(bytes);
      } catch (Exception e) {
        throw new AssertionError(stream.name + ": " + e, e);
      }
      assertTrue(stream.name + " reads as a vector", copy instanceof PersistentRelaxedVector);
      final Vector.Immutable<?> vector = (Vector.Immutable<?>) copy;
      assertEquals(stream.name, stream.expected, new ArrayList<>(vector));
      assertEquals(stream.name + " element classes", classes(stream.expected), classes(vector));
      assertEquals(stream.name + " size", stream.expected.size(), vector.size());
      assertEquals(stream.name + " hash code", stream.expected.hashCode(), vector.hashCode());
      assertValid(stream.name, vector);
      copies.put(stream.name, vector);
    }
    assertSame("empty", Vector.Immutable.of(), copies.get("empty"));
    final Vector.Immutable<?> mixed = copies.get("mixed-types");
    assertSame("mixed-types: two references to one string", mixed.get(7), mixed.get(15));
    assertSame("mixed-types: two references to one nested vector", mixed.get(11), mixed.get(16));
    assertSame("mixed-types: nested empty vector", Vector.Immutable.of(), mixed.get(12));
    assertValid("mixed-types: nested vector", (Vector.Immutable<?>) mixed.get(11));
  }

  @Test
  public void streamThatNamesTheVectorClassIsRejected() throws Exception {
    final byte[] forged = serializeAs(new ForgedVector(), PersistentRelaxedVector.class);
    final Set<String> names = new TreeSet<>();
    assertThrows(InvalidObjectException.class, () -> deserializeRecordingClasses(forged, names));
    assertEquals(
        "classes in the forged stream", Set.of(PersistentRelaxedVector.class.getName()), names);
  }

  @Test
  public void backReferenceFromAnElementReadsAsTheProxy() throws Exception {
    final List<Object> element = new ArrayList<>();
    final Vector.Immutable<Object> vector = Vector.Immutable.of(1, element, 3);
    element.add(vector);
    final Object copy = deserialize(serialize(vector));
    assertTrue("the copy is a vector", copy instanceof PersistentRelaxedVector);
    final Vector.Immutable<Object> copiedVector = (Vector.Immutable<Object>) copy;
    assertEquals(Integer.valueOf(1), copiedVector.get(0));
    assertEquals(Integer.valueOf(3), copiedVector.get(2));
    final Object backReference = ((List<?>) copiedVector.get(1)).get(0);
    assertNotSame("the back-reference", copy, backReference);
    assertEquals("class of the back-reference", PROXY, backReference.getClass().getName());
  }

  @Test
  public void backReferenceThroughAVectorTypedFieldIsRejected() {
    final Holder holder = new Holder();
    final Vector.Immutable<Object> vector = Vector.Immutable.of(holder);
    holder.vector = vector;
    final ClassCastException e =
        assertThrows(ClassCastException.class, () -> deserialize(serialize(vector)));
    assertTrue(e.getMessage(), e.getMessage().contains(PROXY));
  }

  @Test
  public void buildersAreNotSerializable() {
    final NotSerializableException e =
        assertThrows(
            NotSerializableException.class,
            () -> serialize(Vector.Immutable.of(1, 2, 3).asTransient()));
    assertEquals(PersistentRelaxedVector.TransientRelaxedVector.class.getName(), e.getMessage());
  }

  private static void assertValid(String name, Vector.Immutable<?> vector) {
    try {
      PersistentRelaxedVectorOccupancy.check(vector);
    } catch (IllegalStateException | AssertionError e) {
      throw new AssertionError(name + ": " + e.getMessage(), e);
    }
  }

  private static byte[] serialize(Object value) throws IOException {
    final ByteArrayOutputStream byteSink = new ByteArrayOutputStream();
    try (ObjectOutputStream out = new ObjectOutputStream(byteSink)) {
      out.writeObject(value);
    }
    return byteSink.toByteArray();
  }

  private static byte[] serializeAs(Serializable standIn, Class<?> named) throws IOException {
    final ByteArrayOutputStream byteSink = new ByteArrayOutputStream();
    try (ObjectOutputStream out =
        new ObjectOutputStream(byteSink) {
          @Override
          protected void writeClassDescriptor(ObjectStreamClass desc) throws IOException {
            super.writeClassDescriptor(
                desc.forClass() == standIn.getClass() ? ObjectStreamClass.lookup(named) : desc);
          }
        }) {
      out.writeObject(standIn);
    }
    return byteSink.toByteArray();
  }

  private static byte[] streamInTheSerializedForm(int formatVersion, int size, String... items)
      throws IOException {
    final ByteArrayOutputStream byteSink = new ByteArrayOutputStream();
    try (DataOutputStream out = new DataOutputStream(byteSink)) {
      out.writeShort(STREAM_MAGIC);
      out.writeShort(STREAM_VERSION);
      out.writeByte(TC_OBJECT);
      out.writeByte(TC_CLASSDESC);
      out.writeUTF(PROXY);
      out.writeLong(1L);
      out.writeByte(SC_SERIALIZABLE | SC_WRITE_METHOD);
      out.writeShort(0);
      out.writeByte(TC_ENDBLOCKDATA);
      out.writeByte(TC_NULL);
      out.writeByte(TC_BLOCKDATA);
      out.writeByte(2 * Integer.BYTES);
      out.writeInt(formatVersion);
      out.writeInt(size);
      for (String item : items) {
        out.writeByte(TC_STRING);
        out.writeUTF(item);
      }
      out.writeByte(TC_ENDBLOCKDATA);
    }
    return byteSink.toByteArray();
  }

  private static byte[] storedBytes(String name) throws IOException {
    try (InputStream in =
        PersistentRelaxedVectorSerializationTest.class.getResourceAsStream(
            "vector-format-1/" + name + ".ser")) {
      assertNotNull("stored stream " + name, in);
      return in.readAllBytes();
    }
  }

  private static String sha256(byte[] bytes) throws NoSuchAlgorithmException {
    return String.format(
        "%064x", new BigInteger(1, MessageDigest.getInstance("SHA-256").digest(bytes)));
  }

  private static List<Class<?>> classes(List<?> items) {
    return items.stream()
        .map(item -> item == null ? null : item.getClass())
        .collect(Collectors.toList());
  }

  @SuppressWarnings("unchecked")
  private static <T> T deserializeRecordingClasses(byte[] bytes, Set<String> names)
      throws IOException, ClassNotFoundException {
    try (ObjectInputStream in =
        new ObjectInputStream(new ByteArrayInputStream(bytes)) {
          @Override
          protected Class<?> resolveClass(ObjectStreamClass desc)
              throws IOException, ClassNotFoundException {
            names.add(desc.getName());
            return super.resolveClass(desc);
          }
        }) {
      return (T) in.readObject();
    }
  }

  private static int relaxedNodes(PersistentRelaxedVector.AbstractVectorNode<?> node) {
    if (!(node instanceof PersistentRelaxedVector.InnerVectorNode)) {
      return 0;
    }
    final PersistentRelaxedVector.InnerVectorNode<?> inner =
        (PersistentRelaxedVector.InnerVectorNode<?>) node;
    int count = inner.isRegular() ? 0 : 1;
    for (PersistentRelaxedVector.AbstractVectorNode<?> child : inner.content) {
      count += relaxedNodes(child);
    }
    return count;
  }

  @SuppressWarnings("unchecked")
  private static <T> T deserialize(byte[] bytes) throws IOException, ClassNotFoundException {
    try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
      return (T) in.readObject();
    }
  }
}
