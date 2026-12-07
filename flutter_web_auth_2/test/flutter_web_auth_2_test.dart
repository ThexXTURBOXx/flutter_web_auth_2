import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_web_auth_2/flutter_web_auth_2.dart';

void main() {
  const channel = MethodChannel('flutter_web_auth_2');

  setUp(() {
    TestWidgetsFlutterBinding.ensureInitialized();

    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (methodCall) async {
          expect(methodCall.method, 'authenticate');

          expect(
            methodCall.arguments['url'] as String,
            'https://example.com/login',
          );
          expect(methodCall.arguments['callbackUrlScheme'] as String, 'foobar');

          return 'https://example.com/success';
        });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('authenticate', () async {
    expect(
      await FlutterWebAuth2.authenticate(
        url: 'https://example.com/login',
        callbackUrlScheme: 'foobar',
      ),
      'https://example.com/success',
    );
  });

  group('takePendingResult', () {
    setUp(() {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (methodCall) async {
            expect(methodCall.method, 'takePendingResult');
            expect(
              methodCall.arguments['callbackUrlScheme'] as String,
              'foobar',
            );
            return 'foobar://success';
          });
    });

    tearDown(() => debugDefaultTargetPlatformOverride = null);

    test('returns the kept result on Android', () async {
      debugDefaultTargetPlatformOverride = TargetPlatform.android;
      expect(
        await FlutterWebAuth2.takePendingResult(callbackUrlScheme: 'foobar'),
        'foobar://success',
      );
    });

    test('returns null on other platforms', () async {
      debugDefaultTargetPlatformOverride = TargetPlatform.iOS;
      expect(
        await FlutterWebAuth2.takePendingResult(callbackUrlScheme: 'foobar'),
        isNull,
      );
    });
  });

  test('invalid scheme', () async {
    await expectLater(
      FlutterWebAuth2.authenticate(
        url: 'https://example.com/login',
        callbackUrlScheme: 'foobar://test',
      ),
      throwsA(isA<ArgumentError>()),
    );
  });
}
