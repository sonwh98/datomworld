import 'dart:convert' show utf8;
import 'dart:ffi' as ffi;
import 'dart:io' show File, Platform;
import 'dart:typed_data';

typedef _AbiVersionN = ffi.Uint32 Function();
typedef _LastErrorN = ffi.Int64 Function(ffi.Pointer<ffi.Uint8>, ffi.Uint32);
typedef _OpenN =
    ffi.Int64 Function(
      ffi.Pointer<ffi.Uint8>,
      ffi.Uint32,
      ffi.Pointer<ffi.Uint64>,
    );
typedef _CloseN = ffi.Int64 Function(ffi.Uint64);
typedef _AttachN =
    ffi.Int64 Function(ffi.Uint64, ffi.Pointer<ffi.Uint8>, ffi.Uint32);
typedef _DetachN = ffi.Int64 Function(ffi.Uint64, ffi.Uint32);
typedef _SubmitN =
    ffi.Int64 Function(ffi.Uint64, ffi.Pointer<ffi.Uint8>, ffi.Uint32);
typedef _PollN =
    ffi.Int64 Function(
      ffi.Uint64,
      ffi.Pointer<ffi.Uint8>,
      ffi.Uint32,
      ffi.Pointer<ffi.Uint32>,
    );
typedef _MallocN = ffi.Pointer<ffi.Void> Function(ffi.IntPtr);
typedef _FreeN = ffi.Void Function(ffi.Pointer<ffi.Void>);

typedef _OpenD =
    int Function(ffi.Pointer<ffi.Uint8>, int, ffi.Pointer<ffi.Uint64>);
typedef _PollD =
    int Function(int, ffi.Pointer<ffi.Uint8>, int, ffi.Pointer<ffi.Uint32>);
typedef _InputD = int Function(int, ffi.Pointer<ffi.Uint8>, int);

class NativeResult {
  final int rc;
  final String detail;

  NativeResult(this.rc, this.detail);
}

class OpenResult extends NativeResult {
  final int context;

  OpenResult(super.rc, super.detail, this.context);
}

class PollResult extends NativeResult {
  final Uint8List records;

  PollResult(super.rc, super.detail, this.records);
}

class _Bindings {
  final int Function() abiVersion;
  final int Function(ffi.Pointer<ffi.Uint8>, int) lastError;
  final _OpenD open;
  final int Function(int) close;
  final _InputD attach;
  final int Function(int, int) detach;
  final _InputD submit;
  final _PollD poll;
  final ffi.Pointer<ffi.Void> Function(int) malloc;
  final void Function(ffi.Pointer<ffi.Void>) free;

  _Bindings(ffi.DynamicLibrary library, ffi.DynamicLibrary process)
    : abiVersion = library.lookupFunction<_AbiVersionN, int Function()>(
        'jolt_wgpu_abi_version',
      ),
      lastError = library.lookupFunction<
        _LastErrorN,
        int Function(ffi.Pointer<ffi.Uint8>, int)
      >('jolt_wgpu_last_error'),
      open = library.lookupFunction<_OpenN, _OpenD>('jolt_wgpu_open'),
      close = library.lookupFunction<_CloseN, int Function(int)>(
        'jolt_wgpu_close',
      ),
      attach = library.lookupFunction<_AttachN, _InputD>(
        'jolt_wgpu_attach_surface',
      ),
      detach = library.lookupFunction<_DetachN, int Function(int, int)>(
        'jolt_wgpu_detach_surface',
      ),
      submit = library.lookupFunction<_SubmitN, _InputD>(
        'jolt_wgpu_submit_batch',
      ),
      poll = library.lookupFunction<_PollN, _PollD>('jolt_wgpu_poll_facts'),
      malloc = process
          .lookupFunction<_MallocN, ffi.Pointer<ffi.Void> Function(int)>(
            'malloc',
          ),
      free = process
          .lookupFunction<_FreeN, void Function(ffi.Pointer<ffi.Void>)>('free');
}

class JoltWgpu {
  // Dart initializes this field on first use. Importing the library is safe.
  static final _Bindings? _bindings = _tryLoad();

  static String resolveLibraryPath() {
    final environment = Platform.environment;
    final configured =
        environment['JOLT_WGPU_BATCH_LIBRARY'] ??
        environment['JOLT_WGPU_LIBRARY'];
    if (configured != null) return configured;
    if (Platform.isMacOS) {
      return 'build/native/macos/jolt-wgpu/lib/libjolt_wgpu.dylib';
    }
    if (Platform.isWindows) {
      return 'build/native/windows/jolt-wgpu/jolt_wgpu.dll';
    }
    return 'build/native/linux/jolt-wgpu/lib/libjolt_wgpu.so';
  }

  static _Bindings? _tryLoad() {
    try {
      final file = File(resolveLibraryPath());
      if (!file.existsSync()) return null;
      return _Bindings(
        ffi.DynamicLibrary.open(file.absolute.path),
        ffi.DynamicLibrary.process(),
      );
    } catch (_) {
      return null;
    }
  }

  static bool isAvailable() => _bindings != null;

  static _Bindings get _native =>
      _bindings ?? (throw StateError('Native WGPU library unavailable'));

  static T _withBuffer<T>(int length, T Function(ffi.Pointer<ffi.Uint8>) use) {
    final allocated = _native.malloc(length == 0 ? 1 : length);
    if (allocated == ffi.nullptr) {
      throw StateError('Native WGPU allocation failed for $length bytes');
    }
    try {
      final bytes = allocated.cast<ffi.Uint8>();
      bytes.asTypedList(length).fillRange(0, length, 0);
      return use(bytes);
    } finally {
      _native.free(allocated);
    }
  }

  static T _copyIn<T>(
    Uint8List data,
    T Function(ffi.Pointer<ffi.Uint8>, int) use,
  ) {
    return _withBuffer(data.length, (pointer) {
      pointer.asTypedList(data.length).setAll(0, data);
      return use(pointer, data.length);
    });
  }

  static String lastError() {
    final length = _native.lastError(ffi.nullptr, 0);
    if (length < 0 || length > 4096) return 'Native diagnostic unavailable';
    return _withBuffer(length + 1, (out) {
      final rc = _native.lastError(out, length + 1);
      return rc < 0
          ? 'Native diagnostic unavailable'
          : utf8.decode(out.asTypedList(length), allowMalformed: true);
    });
  }

  static NativeResult _result(int rc) =>
      NativeResult(rc, rc < 0 ? lastError() : '');

  static int abiVersion() => _native.abiVersion();

  static OpenResult open(Uint8List descriptor) {
    return _withBuffer(8, (out) {
      final rc = _copyIn(
        descriptor,
        (data, length) => _native.open(data, length, out.cast<ffi.Uint64>()),
      );
      if (rc < 0) return OpenResult(rc, lastError(), 0);
      final words = ByteData.sublistView(out.asTypedList(8));
      // Dart's signed int preserves all bits when passed back as ffi.Uint64.
      final lo = words.getUint32(0, Endian.little);
      final hi = words.getUint32(4, Endian.little);
      return OpenResult(rc, '', lo + hi * 4294967296);
    });
  }

  static NativeResult close(int context) => _result(_native.close(context));

  static NativeResult attachSurface(int context, Uint8List descriptor) =>
      _copyIn(descriptor, (data, length) {
        return _result(_native.attach(context, data, length));
      });

  static NativeResult detachSurface(int context, int slot) =>
      _result(_native.detach(context, slot));

  static NativeResult submitBatch(int context, Uint8List batch) =>
      _copyIn(batch, (data, length) {
        return _result(_native.submit(context, data, length));
      });

  static PollResult pollFacts(int context, int capacity) {
    RangeError.checkValueInInterval(capacity, 0, 0xffffffff, 'capacity');
    return _withBuffer(4, (count) {
      return _withBuffer(capacity, (out) {
        final written = count.cast<ffi.Uint32>();
        final rc = _native.poll(context, out, capacity, written);
        if (rc < 0) return PollResult(rc, lastError(), Uint8List(0));
        return PollResult(
          rc,
          '',
          Uint8List.fromList(out.asTypedList(written.value)),
        );
      });
    });
  }
}
