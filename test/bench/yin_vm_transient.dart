import '../../lib/cljd-out/yin/vm/bench-runner.dart' as bench;

void main(List<String> args) {
  bench.main(args.isEmpty ? null : args[0], args.length < 2 ? null : args[1]);
}
