import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:web_socket_channel/web_socket_channel.dart';
import 'settings_page.dart';

void main() {
  runApp(const MyApp());
}

class MyApp extends StatelessWidget {
  const MyApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Screen Translator',
      theme: ThemeData(
        colorScheme: ColorScheme.fromSeed(seedColor: Colors.deepPurple),
      ),
      home: const MyHomePage(title: 'Screen Translator'),
    );
  }
}

class MyHomePage extends StatefulWidget {
  const MyHomePage({super.key, required this.title});

  final String title;

  @override
  State<MyHomePage> createState() => _MyHomePageState();
}

class _MyHomePageState extends State<MyHomePage> {
  static const MethodChannel _methodChannel = MethodChannel(
    'screen_translator/methods',
  );
  bool isServiceRunning = false;
  WebSocketChannel? _wsChannel;
  Process? _helperProcess;

  Future<void> _startService() async {
    try {
      if (Platform.isAndroid) {
        await _methodChannel.invokeMethod('startService');
      } else if (Platform.isWindows) {
        // Try to start a helper exe in windows/helper/
        final exePath =
            Directory.current.path + r'\\windows\\helper\\helper.exe';
        try {
          _helperProcess = await Process.start(exePath, []);
        } catch (_) {
          // it's okay if not present during development
        }
        // connect to websocket server started by helper
        try {
          _wsChannel = WebSocketChannel.connect(
            Uri.parse('ws://127.0.0.1:9876'),
          );
          _wsChannel!.stream.listen((message) {
            // handle incoming OCR JSON messages
            // TODO: parse and forward to UI/translation
          });
        } catch (e) {
          // no helper server available
        }
      }
      setState(() => isServiceRunning = true);
    } on PlatformException catch (e) {
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(SnackBar(content: Text('Failed to start: ${e.message}')));
    }
  }

  Future<void> _stopService() async {
    try {
      if (Platform.isAndroid) {
        await _methodChannel.invokeMethod('stopService');
      } else if (Platform.isWindows) {
        try {
          _wsChannel?.sink.close();
        } catch (_) {}
        try {
          _helperProcess?.kill();
        } catch (_) {}
      }
      setState(() => isServiceRunning = false);
    } on PlatformException catch (e) {
      ScaffoldMessenger.of(
        context,
      ).showSnackBar(SnackBar(content: Text('Failed to stop: ${e.message}')));
    }
  }

  void _toggleService() {
    if (isServiceRunning) {
      _stopService();
    } else {
      _startService();
    }
  }

  @override
  void dispose() {
    _wsChannel?.sink.close();
    _helperProcess?.kill();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        backgroundColor: Theme.of(context).colorScheme.inversePrimary,
        title: Text(widget.title),
        actions: [
          IconButton(
            icon: const Icon(Icons.settings),
            onPressed: () {
              Navigator.of(
                context,
              ).push(MaterialPageRoute(builder: (_) => const SettingsPage()));
            },
          ),
        ],
      ),
      body: Center(
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            Text(
              "Service: ${isServiceRunning ? 'Running' : 'Stopped'}",
              style: const TextStyle(fontSize: 20),
            ),
            const SizedBox(height: 12),
            const Text(
              'Use the Start button to enable capture + OCR (Android or Windows helper).',
            ),
          ],
        ),
      ),
      floatingActionButton: FloatingActionButton.extended(
        onPressed: _toggleService,
        label: Text(isServiceRunning ? 'Stop' : 'Start'),
        icon: Icon(isServiceRunning ? Icons.stop : Icons.play_arrow),
      ),
    );
  }
}
