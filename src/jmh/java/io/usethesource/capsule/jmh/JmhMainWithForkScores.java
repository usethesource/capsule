/**
 * Copyright (c) Michael Steindorfer <Centrum Wiskunde & Informatica> and Contributors.
 * All rights reserved.
 *
 * This file is licensed under the BSD 2-Clause License, which accompanies this project
 * and is available under https://opensource.org/licenses/BSD-2-Clause.
 */
package io.usethesource.capsule.jmh;

import java.util.Arrays;
import java.util.Collection;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.openjdk.jmh.Main;
import org.openjdk.jmh.infra.BenchmarkParams;
import org.openjdk.jmh.results.RunResult;
import org.openjdk.jmh.runner.Runner;
import org.openjdk.jmh.runner.options.CommandLineOptions;

/**
 * Runs JMH with the given command line, then prints the score of each fork, sorted, for each
 * benchmark and parameter set. The JIT can settle each JVM at a score of its own, and the JMH
 * summary shows only the mean and error over all forks.
 */
public final class JmhMainWithForkScores {

  private JmhMainWithForkScores() {}

  public static void main(String[] args) throws Exception {
    final CommandLineOptions options = new CommandLineOptions(args);
    if (options.shouldHelp()
        || options.shouldList()
        || options.shouldListWithParams()
        || options.shouldListProfilers()
        || options.shouldListResultFormats()) {
      Main.main(args);
      return;
    }

    final Collection<RunResult> runs = new Runner(options).run();
    final Set<String> varyingParams = varyingParams(runs);

    System.out.println();
    System.out.println("Score per fork, sorted; max/min is the highest over the lowest score:");
    for (RunResult run : runs) {
      final BenchmarkParams params = run.getParams();
      final double[] scores =
          run.getBenchmarkResults().stream()
              .mapToDouble(fork -> fork.getPrimaryResult().getScore())
              .sorted()
              .toArray();
      System.out.println(
          String.format(
              Locale.ROOT,
              "%s %s%s: %s %s; max/min %.2f",
              shortName(params.getBenchmark()),
              params.getMode().shortLabel(),
              varyingParams.stream()
                  .filter(key -> params.getParam(key) != null)
                  .map(key -> " " + key + "=" + params.getParam(key))
                  .collect(Collectors.joining()),
              Arrays.stream(scores)
                  .mapToObj(score -> String.format(Locale.ROOT, "%.3f", score))
                  .collect(Collectors.joining(" ")),
              run.getPrimaryResult().getScoreUnit(),
              scores[scores.length - 1] / scores[0]));
    }
  }

  private static Set<String> varyingParams(final Collection<RunResult> runs) {
    final Set<String> keys = new TreeSet<>();
    for (RunResult run : runs) {
      keys.addAll(run.getParams().getParamsKeys());
    }
    keys.removeIf(key ->
        runs.stream()
                .map(run -> run.getParams().getParam(key))
                .filter(Objects::nonNull)
                .distinct()
                .count()
            < 2);
    return keys;
  }

  private static String shortName(final String benchmark) {
    return benchmark.substring(benchmark.lastIndexOf('.', benchmark.lastIndexOf('.') - 1) + 1);
  }
}
