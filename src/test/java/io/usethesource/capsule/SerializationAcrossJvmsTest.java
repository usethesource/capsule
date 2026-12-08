/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule;

import static io.usethesource.capsule.SerializationStreams.deserialize;
import static io.usethesource.capsule.SerializationStreams.serialize;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import io.usethesource.capsule.core.PersistentBidirectionalTrieSetMultimap;
import io.usethesource.capsule.core.PersistentTrieMap;
import io.usethesource.capsule.core.PersistentTrieSet;
import io.usethesource.capsule.core.PersistentTrieSetMultimap;
import java.io.File;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.DayOfWeek;
import java.time.Month;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

public class SerializationAcrossJvmsTest {

  private static Set.Immutable<Object> days() {
    return PersistentTrieSet.of((Object[]) DayOfWeek.values());
  }

  private static Map.Immutable<Object, Object> dayNumbers() {
    final Map.Transient<Object, Object> builder = PersistentTrieMap.transientOf();
    for (DayOfWeek day : DayOfWeek.values()) {
      builder.__put(day, day.getValue());
    }
    return builder.freeze();
  }

  private static SetMultimap.Immutable<Object, Object> signedDayNumbers() {
    final SetMultimap.Transient<Object, Object> builder = PersistentTrieSetMultimap.transientOf();
    for (DayOfWeek day : DayOfWeek.values()) {
      builder.__insert(day, day.getValue());
      builder.__insert(day, -day.getValue());
    }
    return builder.freeze();
  }

  private static BinaryRelation.Immutable<Object, Object> dayMonths() {
    final BinaryRelation.Transient<Object, Object> builder =
        PersistentBidirectionalTrieSetMultimap.transientOf();
    for (DayOfWeek day : DayOfWeek.values()) {
      builder.__insert(day, Month.of(day.getValue()));
      builder.__insert(day, Month.of(day.getValue() + 5));
    }
    return builder.freeze();
  }

  public static final class EnumKeyReader {

    public static void main(String[] args) throws Exception {
      final List<Object> collections = deserialize(Files.readAllBytes(Paths.get(args[0])));
      boolean hashCodesDiffer = true;
      int next = 1;
      for (DayOfWeek day : DayOfWeek.values()) {
        hashCodesDiffer &= day.hashCode() != Integer.parseInt(args[next++]);
      }
      for (Month month : Month.values()) {
        hashCodesDiffer &= month.hashCode() != Integer.parseInt(args[next++]);
      }
      System.out.println("hashCodesDiffer=" + hashCodesDiffer);

      final Set.Immutable<Object> set = (Set.Immutable<Object>) collections.get(0);
      int found = 0;
      for (DayOfWeek day : DayOfWeek.values()) {
        found += set.contains(day) ? 1 : 0;
      }
      System.out.println("set.found=" + found);
      System.out.println("set.equalsFresh=" + set.equals(days()));
      System.out.println("set.sizeAfterInsert=" + set.__insert(DayOfWeek.MONDAY).size());

      final Map.Immutable<Object, Object> map = (Map.Immutable<Object, Object>) collections.get(1);
      found = 0;
      for (DayOfWeek day : DayOfWeek.values()) {
        found += Integer.valueOf(day.getValue()).equals(map.get(day)) ? 1 : 0;
      }
      System.out.println("map.found=" + found);
      System.out.println("map.equalsFresh=" + map.equals(dayNumbers()));
      System.out.println("map.sizeAfterPut=" + map.__put(DayOfWeek.MONDAY, 1).size());

      final SetMultimap.Immutable<Object, Object> multimap =
          (SetMultimap.Immutable<Object, Object>) collections.get(2);
      found = 0;
      for (DayOfWeek day : DayOfWeek.values()) {
        found += multimap.get(day).size() == 2 ? 1 : 0;
      }
      System.out.println("multimap.found=" + found);
      System.out.println("multimap.equalsFresh=" + multimap.equals(signedDayNumbers()));
      System.out.println("multimap.sizeAfterInsert=" + multimap.__insert(DayOfWeek.MONDAY, 1)
          .size());

      final BinaryRelation.Immutable<Object, Object> relation =
          (BinaryRelation.Immutable<Object, Object>) collections.get(3);
      found = 0;
      for (DayOfWeek day : DayOfWeek.values()) {
        found += relation.get(day).size() == 2 ? 1 : 0;
      }
      System.out.println("relation.found=" + found);
      found = 0;
      for (Month month : Month.values()) {
        found += relation.inverse().get(month).isEmpty() ? 0 : 1;
      }
      System.out.println("relation.inverseFound=" + found);
      System.out.println("relation.equalsFresh=" + relation.equals(dayMonths()));
    }
  }

  public static final class UnusableSetFactory {

    public static Set.Immutable<Object> of() {
      throw new UnsupportedOperationException("UnusableSetFactory.of");
    }

    public static Set.Immutable<Object> of(Object key0) {
      throw new UnsupportedOperationException("UnusableSetFactory.of");
    }

    public static Set.Immutable<Object> of(Object key0, Object key1) {
      throw new UnsupportedOperationException("UnusableSetFactory.of");
    }

    public static Set.Immutable<Object> of(Object... keys) {
      throw new UnsupportedOperationException("UnusableSetFactory.of");
    }

    public static Set.Transient<Object> transientOf() {
      throw new UnsupportedOperationException("UnusableSetFactory.transientOf");
    }

    public static Set.Transient<Object> transientOf(Object... keys) {
      throw new UnsupportedOperationException("UnusableSetFactory.transientOf");
    }
  }

  public static final class CollectionReader {

    public static void main(String[] args) throws Exception {
      boolean redirected;
      try {
        Set.Transient.of();
        redirected = false;
      } catch (RuntimeException e) {
        redirected = true;
      }
      System.out.println("factoryRedirected=" + redirected);
      try {
        final List<Object> collections = deserialize(Files.readAllBytes(Paths.get(args[0])));
        final Set.Immutable<?> set = (Set.Immutable<?>) collections.get(0);
        System.out.println("set.class=" + set.getClass().getName());
        System.out.println("set.size=" + set.size());
        final SetMultimap.Immutable<?, ?> multimap = (SetMultimap.Immutable<?, ?>) collections.get(1);
        System.out.println("multimap.class=" + multimap.getClass().getName());
        System.out.println("multimap.size=" + multimap.size());
      } catch (RuntimeException e) {
        System.out.println("readFailure=" + e);
      }
    }
  }

  @Test
  public void enumKeysAreFoundAfterReadingInAnotherJvm() throws Exception {
    final List<String> arguments = new ArrayList<>();
    for (DayOfWeek day : DayOfWeek.values()) {
      arguments.add(Integer.toString(day.hashCode()));
    }
    for (Month month : Month.values()) {
      arguments.add(Integer.toString(month.hashCode()));
    }
    final java.util.Map<String, String> result = readInAnotherJvm(EnumKeyReader.class,
        List.of(days(), dayNumbers(), signedDayNumbers(), dayMonths()), List.of(), arguments);

    assertEquals("the reading JVM gives every enum constant another hash code", "true",
        result.get("hashCodesDiffer"));
    assertEquals("days found in the set", "7", result.get("set.found"));
    assertEquals("the set equals a set built in the reading JVM", "true",
        result.get("set.equalsFresh"));
    assertEquals("size of the set after inserting MONDAY", "7",
        result.get("set.sizeAfterInsert"));
    assertEquals("days found in the map", "7", result.get("map.found"));
    assertEquals("the map equals a map built in the reading JVM", "true",
        result.get("map.equalsFresh"));
    assertEquals("size of the map after putting MONDAY", "7", result.get("map.sizeAfterPut"));
    assertEquals("days found in the multimap", "7", result.get("multimap.found"));
    assertEquals("the multimap equals a multimap built in the reading JVM", "true",
        result.get("multimap.equalsFresh"));
    assertEquals("size of the multimap after inserting (MONDAY, 1)", "14",
        result.get("multimap.sizeAfterInsert"));
    assertEquals("days found in the relation", "7", result.get("relation.found"));
    assertEquals("months found in the inverse of the relation", "12",
        result.get("relation.inverseFound"));
    assertEquals("the relation equals a relation built in the reading JVM", "true",
        result.get("relation.equalsFresh"));
  }

  @Test
  public void readingASetOrAMultimapWithDistinctKeyHashCodesDoesNotUseTheConfiguredSetFactory()
      throws Exception {
    final Set.Transient<Object> set = PersistentTrieSet.transientOf();
    final SetMultimap.Transient<Object, Object> multimap = PersistentTrieSetMultimap.transientOf();
    for (int i = 0; i < 100; i++) {
      set.__insert(i);
      multimap.__insert(i % 10, i);
    }
    final java.util.Set<Integer> keyHashCodes = new java.util.HashSet<>();
    for (Object key : multimap.keySet()) {
      keyHashCodes.add(key.hashCode());
    }
    assertEquals("distinct hash codes of the multimap keys", 10, keyHashCodes.size());
    final java.util.Map<String, String> result = readInAnotherJvm(CollectionReader.class,
        List.of(set.freeze(), multimap.freeze()),
        List.of("-Dio.usethesource.capsule.Set.targetClass=" + UnusableSetFactory.class.getName()),
        List.of());
    assertEquals("the reading JVM uses the configured set factory", "true",
        result.get("factoryRedirected"));
    assertEquals("failure of the read", null, result.get("readFailure"));
    assertEquals("class of the set", PersistentTrieSet.class.getName(), result.get("set.class"));
    assertEquals("size of the set", "100", result.get("set.size"));
    assertEquals("class of the multimap", PersistentTrieSetMultimap.class.getName(),
        result.get("multimap.class"));
    assertEquals("size of the multimap", "100", result.get("multimap.size"));
  }

  private static java.util.Map<String, String> readInAnotherJvm(Class<?> reader, Object written,
      List<String> options, List<String> arguments) throws Exception {
    final Path stream = Files.createTempFile("capsule-serialization", ".ser");
    final Path log = Files.createTempFile("capsule-serialization", ".log");
    try {
      Files.write(stream, serialize(written));
      final List<String> command = new ArrayList<>();
      command.add(Paths.get(System.getProperty("java.home"), "bin", "java").toString());
      if (ManagementFactory.getRuntimeMXBean().getInputArguments().contains("--enable-preview")) {
        command.add("--enable-preview");
      }
      command.addAll(options);
      command.add("-cp");
      command.add(codeSource(SerializationAcrossJvmsTest.class) + File.pathSeparator
          + codeSource(PersistentTrieSet.class));
      command.add(reader.getName());
      command.add(stream.toString());
      command.addAll(arguments);
      final Process process = new ProcessBuilder(command).redirectErrorStream(true)
          .redirectOutput(log.toFile()).start();
      final boolean ended = process.waitFor(2, TimeUnit.MINUTES);
      if (!ended) {
        process.destroyForcibly().waitFor();
      }
      final String output = new String(Files.readAllBytes(log), StandardCharsets.UTF_8);
      assertTrue("the reading JVM ends in time; output:\n" + output, ended);
      assertEquals("exit code of the reading JVM; output:\n" + output, 0, process.exitValue());
      final java.util.Map<String, String> result = new HashMap<>();
      for (String line : output.split("\\R")) {
        final int separator = line.indexOf('=');
        if (separator > 0) {
          result.put(line.substring(0, separator), line.substring(separator + 1));
        }
      }
      return result;
    } finally {
      Files.deleteIfExists(stream);
      Files.deleteIfExists(log);
    }
  }

  private static String codeSource(Class<?> c) throws Exception {
    return Paths.get(c.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
  }
}
