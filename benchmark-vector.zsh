#!/bin/zsh

# Usage:
# `./benchmark-vector.zsh` ..................... benchmark run-time performance and memory footprint
# `./benchmark-vector.zsh time` ................ benchmark run-time performance only
# `./benchmark-vector.zsh space` ............... benchmark memory footprint only
# `./benchmark-vector.zsh jit-one-c2-thread` ... benchmark the edits with one C2 compiler thread
# `./benchmark-vector.zsh jit-no-tiered` ....... benchmark the edits without tiered compilation
#
# The benchmarks compact their fixtures at the end of setup (see HeapLayoutState). The run-time
# benchmarks also write their console output to build/reports/jmh/*-console.txt, because only the
# console shows the GC counts of each trial. The run-time benchmarks run in FORKS forks, and
# JmhMainWithForkScores lists the score of each fork. The jit-* selectors are a diagnostic for
# forks with a slower score, not a source of headline numbers. A slower fork can remain with either
# selector.

set -euo pipefail

benchmark_selector=${1:-}

export PARAM_SIZE="8,2048,262144,1048576,4194304"
export PARAM_SIZE_SMALL="0,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16"
# VF_SCALA is Scala 2.13's Vector, a radix-balanced finger tree without size tables or a display.
# It is not an RRB tree.
export PARAM_VALUE_FACTORY="VF_CAPSULE,VF_SCALA,VF_CLOJURE,VF_CLOJURE_RRB,VF_BIFURCAN,VF_PAGURO"
# Splice-built fixtures run on VF_CAPSULE and VF_BIFURCAN only. Each splice concatenates two long
# parts. VF_SCALA builds a new vector from them, and VF_CLOJURE appends one element at a time. Their
# setup time grows more than tenfold per fourfold size: 27 s at 2^20 elements for VF_SCALA, and 17 s
# at 2^16 for VF_CLOJURE. On VF_CLOJURE_RRB, subvec throws ArrayIndexOutOfBoundsException in the
# history for 2^20 elements. On VF_PAGURO, join misplaces elements, and the fixture check fails.
export PARAM_VALUE_FACTORY_SPLICE="VF_CAPSULE,VF_BIFURCAN"
# Prepend-built fixtures leave out VF_CLOJURE (pushFront copies the whole vector, so a fixture
# takes O(n^2)) and VF_CLOJURE_RRB (a catvec per element: one fixture of 2^20 elements took more
# than ten minutes).
export PARAM_VALUE_FACTORY_PUSH_FRONT="VF_CAPSULE,VF_SCALA,VF_BIFURCAN,VF_PAGURO"
# Insert-built fixtures, timeInsertAt, timeDelete and timeEqualsDeltaDuplicate call insertAt or
# delete, which only the Capsule and Paguro adapters implement.
export PARAM_VALUE_FACTORY_INSERT="VF_CAPSULE,VF_PAGURO"
# Concatenation-built fixtures leave out VF_PAGURO, so only VF_CAPSULE runs timeInsertAt and
# timeDelete on them. In Paguro 3.10.3, a join of a short operand onto a tree that join built can
# put the operand's first element at index 0. The fixture check then fails.
export PARAM_VALUE_FACTORY_CONCATENATE="VF_CAPSULE,VF_SCALA,VF_CLOJURE,VF_CLOJURE_RRB,VF_BIFURCAN"
# Without export, so that set -e stops the script if Gradle fails.
MEMORY_MEASURER_AGENT="$(./gradlew memoryMeasurerLocation --quiet)"
export HEAP_OPTIONS="-Xms4g -Xmx4g"
export FORKS=6

./gradlew jmhJar --quiet
jmh_jars=($PWD/build/libs/*-jmh.jar(N))
if (( ${#jmh_jars} != 1 )); then
  print -u2 "Expected one *-jmh.jar in build/libs, found ${#jmh_jars}: ${jmh_jars}"
  exit 1
fi
JMH_JAR=$jmh_jars[1]
mkdir -p build/reports/jmh

run_edit_benchmarks() {
  local log_suffix=$1
  local fork_options="$HEAP_OPTIONS${2:+ $2}"

  java -cp $JMH_JAR io.usethesource.capsule.jmh.JmhMainWithForkScores \
    "JmhListBenchmarks.time(PushBack|PushFront|Update|SequentialUpdateChain)$" \
    -foe true -f $FORKS -i 3 -wi 3 -prof gc \
    -jvmArgsAppend "$fork_options" \
    -p producer=PURE_INTEGER \
    -p size=$PARAM_SIZE \
    -p valueFactoryFactory=$PARAM_VALUE_FACTORY \
    -rf text -rff build/reports/jmh/log-jmh-persistent-vector-time-edit$log_suffix.txt \
    | tee build/reports/jmh/log-jmh-persistent-vector-time-edit$log_suffix-console.txt

  java -cp $JMH_JAR io.usethesource.capsule.jmh.JmhMainWithForkScores \
    'JmhVector(ConcatBenchmarks.concatenate|EditBenchmarks.(immutableBatch|transientBatch))$' \
    -foe true -f $FORKS -wi 5 -i 5 -w 1s -r 1s -prof gc \
    -jvmArgsAppend "$fork_options" \
    -rf text -rff build/reports/jmh/log-jmh-vector-structure$log_suffix.txt \
    | tee build/reports/jmh/log-jmh-vector-structure$log_suffix-console.txt
}

run_cut_and_edit_benchmarks() {
  local benchmarks=$1
  local construction=$2
  local value_factories=$3
  local log_suffix=$4

  java -cp $JMH_JAR io.usethesource.capsule.jmh.JmhMainWithForkScores \
    "JmhList(Delta)?Benchmarks.time($benchmarks)$" \
    -foe true -f $FORKS -i 5 -wi 5 -prof gc \
    -jvmArgsAppend "$HEAP_OPTIONS" \
    -p producer=PURE_INTEGER \
    -p size=$PARAM_SIZE \
    -p valueFactoryFactory=$value_factories \
    -p construction=$construction \
    -rf text -rff build/reports/jmh/log-jmh-persistent-vector-time-$log_suffix.txt \
    | tee build/reports/jmh/log-jmh-persistent-vector-time-$log_suffix-console.txt
}

####
# MEASURE RUNTIMES
##################################

if [[ -z "$benchmark_selector" || "$benchmark_selector" == "time" ]]; then
  java -cp $JMH_JAR io.usethesource.capsule.jmh.JmhMainWithForkScores \
    "JmhListBenchmarks.time(Concatenate|Iteration|HotRandomGet|HotDependentRandomGet|HotSequentialGet|EqualsRealDuplicate|EqualsConcatTakeDuplicate|BuildWithBuilder|BuildWithPushBack)$" \
    -foe true -f $FORKS -i 5 -wi 5 \
    -jvmArgsAppend "$HEAP_OPTIONS" \
    -p producer=PURE_INTEGER \
    -p size=$PARAM_SIZE \
    -p valueFactoryFactory=$PARAM_VALUE_FACTORY \
    -rf text -rff build/reports/jmh/log-jmh-persistent-vector-time.txt \
    | tee build/reports/jmh/log-jmh-persistent-vector-time-console.txt

  run_edit_benchmarks ""

  run_cut_and_edit_benchmarks "Take|Drop|Slice" PUSH_BACK $PARAM_VALUE_FACTORY cut-push-back
  run_cut_and_edit_benchmarks "Take|Drop|Slice" CONCATENATE $PARAM_VALUE_FACTORY_CONCATENATE \
    cut-concatenate
  run_cut_and_edit_benchmarks "Take|Drop|Slice" RANDOM_INSERT $PARAM_VALUE_FACTORY_INSERT \
    cut-random-insert
  run_cut_and_edit_benchmarks "InsertAt|Delete" PUSH_BACK $PARAM_VALUE_FACTORY_INSERT \
    insert-delete-push-back
  run_cut_and_edit_benchmarks "InsertAt|Delete" CONCATENATE VF_CAPSULE insert-delete-concatenate
  run_cut_and_edit_benchmarks "InsertAt|Delete" RANDOM_INSERT $PARAM_VALUE_FACTORY_INSERT \
    insert-delete-random-insert

  java -cp $JMH_JAR io.usethesource.capsule.jmh.JmhMainWithForkScores \
    "JmhListDeltaBenchmarks.timeEqualsDeltaDuplicate$" \
    -foe true -f $FORKS -i 5 -wi 5 \
    -jvmArgsAppend "$HEAP_OPTIONS" \
    -p producer=PURE_INTEGER \
    -p size=$PARAM_SIZE \
    -p valueFactoryFactory=$PARAM_VALUE_FACTORY_INSERT \
    -rf text -rff build/reports/jmh/log-jmh-persistent-vector-time-equals-delta.txt \
    | tee build/reports/jmh/log-jmh-persistent-vector-time-equals-delta-console.txt

  java -cp $JMH_JAR io.usethesource.capsule.jmh.JmhMainWithForkScores \
    "JmhListBenchmarks.time(Iteration|HotRandomGet|HotDependentRandomGet|HotSequentialGet)$" \
    -foe true -f $FORKS -i 5 -wi 5 \
    -jvmArgsAppend "$HEAP_OPTIONS" \
    -p producer=PURE_INTEGER \
    -p size=$PARAM_SIZE \
    -p valueFactoryFactory=$PARAM_VALUE_FACTORY_PUSH_FRONT \
    -p construction=PUSH_FRONT \
    -rf text -rff build/reports/jmh/log-jmh-persistent-vector-time-push-front.txt \
    | tee build/reports/jmh/log-jmh-persistent-vector-time-push-front-console.txt

  java -cp $JMH_JAR io.usethesource.capsule.jmh.JmhMainWithForkScores \
    "JmhListBenchmarks.time(Iteration|HotRandomGet|HotDependentRandomGet|HotSequentialGet)$" \
    -foe true -f $FORKS -i 5 -wi 5 \
    -jvmArgsAppend "$HEAP_OPTIONS" \
    -p producer=PURE_INTEGER \
    -p size=$PARAM_SIZE \
    -p valueFactoryFactory=$PARAM_VALUE_FACTORY_INSERT \
    -p construction=RANDOM_INSERT \
    -rf text -rff build/reports/jmh/log-jmh-persistent-vector-time-random-insert.txt \
    | tee build/reports/jmh/log-jmh-persistent-vector-time-random-insert-console.txt

  java -cp $JMH_JAR io.usethesource.capsule.jmh.JmhMainWithForkScores \
    "JmhListBenchmarks.time(Iteration|HotRandomGet|HotDependentRandomGet|HotSequentialGet)$" \
    -foe true -f $FORKS -i 5 -wi 5 \
    -jvmArgsAppend "$HEAP_OPTIONS" \
    -p producer=PURE_INTEGER \
    -p size=$PARAM_SIZE \
    -p valueFactoryFactory=$PARAM_VALUE_FACTORY_SPLICE \
    -p construction=SPLICE \
    -rf text -rff build/reports/jmh/log-jmh-persistent-vector-time-splice.txt \
    | tee build/reports/jmh/log-jmh-persistent-vector-time-splice-console.txt
fi

if [[ "$benchmark_selector" == "jit-one-c2-thread" ]]; then
  run_edit_benchmarks "-one-c2-thread" "-XX:CICompilerCount=2"
fi

if [[ "$benchmark_selector" == "jit-no-tiered" ]]; then
  run_edit_benchmarks "-no-tiered" "-XX:-TieredCompilation"
fi

###
# MEASURE MEMORY FOOTPRINT
#################################

if [[ -z "$benchmark_selector" || "$benchmark_selector" == "space" ]]; then
  # The memory measurer reflects into every field of the measured objects, such as the
  # AtomicReference mutator tokens of transient-built nodes. The forks inherit these options; add
  # more fork options with -jvmArgsAppend, because -jvmArgs drops the -javaagent.
  java --add-opens java.base/java.lang=ALL-UNNAMED \
    --add-opens java.base/java.util.concurrent.atomic=ALL-UNNAMED \
    -javaagent:$MEMORY_MEASURER_AGENT -jar $JMH_JAR \
    "JmhListBenchmarks.footprint$" \
    -foe true -f 1 -bm ss \
    -jvmArgsAppend "$HEAP_OPTIONS" \
    -p producer=PURE_INTEGER \
    -p size=$PARAM_SIZE \
    -p valueFactoryFactory=$PARAM_VALUE_FACTORY \
    -prof io.usethesource.capsule.jmh.profiler.MemoryFootprintProfiler \
    -rf text -rff build/reports/jmh/log-jmh-persistent-vector-space.txt

  java --add-opens java.base/java.lang=ALL-UNNAMED \
    --add-opens java.base/java.util.concurrent.atomic=ALL-UNNAMED \
    -javaagent:$MEMORY_MEASURER_AGENT -jar $JMH_JAR \
    "JmhListBenchmarks.footprint$" \
    -foe true -f 1 -bm ss \
    -jvmArgsAppend "$HEAP_OPTIONS" \
    -p producer=PURE_INTEGER \
    -p size=$PARAM_SIZE_SMALL \
    -p valueFactoryFactory=$PARAM_VALUE_FACTORY \
    -prof io.usethesource.capsule.jmh.profiler.MemoryFootprintProfiler \
    -rf text -rff build/reports/jmh/log-jmh-persistent-vector-space-small.txt

  java --add-opens java.base/java.lang=ALL-UNNAMED \
    --add-opens java.base/java.util.concurrent.atomic=ALL-UNNAMED \
    -javaagent:$MEMORY_MEASURER_AGENT -jar $JMH_JAR \
    "JmhListBenchmarks.footprint$" \
    -foe true -f 1 -bm ss \
    -jvmArgsAppend "$HEAP_OPTIONS" \
    -p producer=PURE_INTEGER \
    -p size=$PARAM_SIZE \
    -p valueFactoryFactory=$PARAM_VALUE_FACTORY_PUSH_FRONT \
    -p construction=PUSH_FRONT \
    -prof io.usethesource.capsule.jmh.profiler.MemoryFootprintProfiler \
    -rf text -rff build/reports/jmh/log-jmh-persistent-vector-space-push-front.txt

  java --add-opens java.base/java.lang=ALL-UNNAMED \
    --add-opens java.base/java.util.concurrent.atomic=ALL-UNNAMED \
    -javaagent:$MEMORY_MEASURER_AGENT -jar $JMH_JAR \
    "JmhListBenchmarks.footprint$" \
    -foe true -f 1 -bm ss \
    -jvmArgsAppend "$HEAP_OPTIONS" \
    -p producer=PURE_INTEGER \
    -p size=$PARAM_SIZE \
    -p valueFactoryFactory=$PARAM_VALUE_FACTORY_SPLICE \
    -p construction=SPLICE \
    -prof io.usethesource.capsule.jmh.profiler.MemoryFootprintProfiler \
    -rf text -rff build/reports/jmh/log-jmh-persistent-vector-space-splice.txt
fi
