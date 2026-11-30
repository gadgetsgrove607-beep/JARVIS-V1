import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

void main() {
  WidgetsFlutterBinding.ensureInitialized();
  runApp(const JarvisApp());
}

class JarvisApp extends StatelessWidget {
  const JarvisApp({super.key});

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      debugShowCheckedModeBanner: false,
      title: 'JARVIS V2',
      theme: ThemeData(
        brightness: Brightness.dark,
        useMaterial3: true,
        scaffoldBackgroundColor: const Color(0xFF070A0F),
        colorScheme: ColorScheme.fromSeed(
          seedColor: const Color(0xFF55D6FF),
          brightness: Brightness.dark,
        ),
      ),
      home: const JarvisHome(),
    );
  }
}

class JarvisHome extends StatefulWidget {
  const JarvisHome({super.key});

  @override
  State<JarvisHome> createState() => _JarvisHomeState();
}

class _JarvisHomeState extends State<JarvisHome> {
  static const channel = MethodChannel('jarvis.v2/voice');

  String status = 'READY';
  String detail = 'Wake engine is idle';
  bool running = false;
  final List<String> events = [];

  @override
  void initState() {
    super.initState();
    channel.setMethodCallHandler((call) async {
      if (call.method == 'voiceStatus') {
        final map = Map<String, dynamic>.from(call.arguments as Map);
        setState(() {
          status = (map['status'] ?? 'READY').toString();
          detail = (map['detail'] ?? '').toString();
          running = map['running'] == true;
        });
      }
      if (call.method == 'command') {
        final text = (call.arguments ?? '').toString();
        setState(() {
          events.insert(0, text);
          if (events.length > 8) events.removeLast();
          status = 'EXECUTING';
          detail = text;
        });
      }
    });
  }

  Future<void> start() async {
    try {
      await channel.invokeMethod('startVoice');
      setState(() {
        running = true;
        status = 'STARTING';
        detail = 'Starting microphone service';
      });
    } on PlatformException catch (e) {
      setState(() {
        status = 'ERROR';
        detail = e.message ?? 'Unable to start voice service';
      });
    }
  }

  Future<void> stop() async {
    await channel.invokeMethod('stopVoice');
    setState(() {
      running = false;
      status = 'READY';
      detail = 'Wake engine stopped';
    });
  }

  Future<void> manual() async {
    try {
      await channel.invokeMethod('manualCommand');
    } on PlatformException catch (e) {
      setState(() {
        status = 'ERROR';
        detail = e.message ?? 'Unable to start manual mode';
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final active = running && status != 'ERROR';
    return Scaffold(
      body: SafeArea(
        child: LayoutBuilder(
          builder: (context, c) {
            final wide = c.maxWidth >= 760;
            return Padding(
              padding: const EdgeInsets.all(24),
              child: wide
                  ? Row(children: [
                      Expanded(flex: 6, child: _orbPanel(active)),
                      const SizedBox(width: 24),
                      Expanded(flex: 5, child: _sidePanel()),
                    ])
                  : ListView(
                      children: [
                        _topBar(),
                        const SizedBox(height: 20),
                        _orbPanel(active),
                        const SizedBox(height: 20),
                        _sidePanel(),
                      ],
                    ),
            );
          },
        ),
      ),
    );
  }

  Widget _topBar() {
    return Row(
      children: [
        const Icon(Icons.auto_awesome, size: 28),
        const SizedBox(width: 10),
        const Text('JARVIS', style: TextStyle(fontSize: 25, fontWeight: FontWeight.w800)),
        const Spacer(),
        _pill('MIC', running),
        const SizedBox(width: 8),
        _pill('WAKE', running),
      ],
    );
  }

  Widget _orbPanel(bool active) {
    return Card(
      color: const Color(0xFF0B111A),
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 28, vertical: 38),
        child: Column(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            if (MediaQuery.of(context).size.width < 760) _topBar(),
            const SizedBox(height: 20),
            AnimatedContainer(
              duration: const Duration(milliseconds: 400),
              width: active ? 220 : 190,
              height: active ? 220 : 190,
              decoration: BoxDecoration(
                shape: BoxShape.circle,
                border: Border.all(
                  width: 2,
                  color: active ? const Color(0xFF55D6FF) : const Color(0xFF38414E),
                ),
                boxShadow: active
                    ? [
                        const BoxShadow(
                          color: Color(0x6655D6FF),
                          blurRadius: 45,
                          spreadRadius: 8,
                        ),
                      ]
                    : null,
              ),
              child: Center(
                child: Icon(
                  active ? Icons.graphic_eq : Icons.mic_none_rounded,
                  size: 74,
                  color: active ? const Color(0xFF55D6FF) : Colors.white54,
                ),
              ),
            ),
            const SizedBox(height: 28),
            Text(
              status,
              style: const TextStyle(
                fontSize: 30,
                letterSpacing: 4,
                fontWeight: FontWeight.w800,
              ),
            ),
            const SizedBox(height: 8),
            Text(detail, textAlign: TextAlign.center, style: const TextStyle(color: Colors.white54)),
            const SizedBox(height: 28),
            FilledButton.icon(
              onPressed: running ? stop : start,
              icon: Icon(running ? Icons.stop_rounded : Icons.play_arrow_rounded),
              label: Text(running ? 'STOP WAKE ENGINE' : 'START WAKE ENGINE'),
            ),
            const SizedBox(height: 10),
            OutlinedButton.icon(
              onPressed: manual,
              icon: const Icon(Icons.keyboard_voice_rounded),
              label: const Text('MANUAL COMMAND'),
            ),
          ],
        ),
      ),
    );
  }

  Widget _sidePanel() {
    return Column(
      children: [
        _infoCard('WAKE PHRASES', const [
          'Hey Jarvis',
          'Hi Jarvis',
          'Hii Jarvis',
          'Hello Jarvis',
          'Jarvis',
        ]),
        const SizedBox(height: 14),
        _infoCard('ACTIVITY', events.isEmpty ? ['No commands yet'] : events),
        const SizedBox(height: 14),
        const Text(
          'For reliable long-running voice service, keep JARVIS battery usage unrestricted.',
          style: TextStyle(color: Colors.white38, fontSize: 12),
        ),
      ],
    );
  }

  Widget _infoCard(String title, List<String> rows) {
    return Card(
      color: const Color(0xFF0B111A),
      child: Padding(
        padding: const EdgeInsets.all(18),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(title, style: const TextStyle(letterSpacing: 1.5, fontWeight: FontWeight.bold)),
            const SizedBox(height: 12),
            for (final row in rows)
              Padding(
                padding: const EdgeInsets.symmetric(vertical: 5),
                child: Row(
                  children: [
                    const Icon(Icons.chevron_right_rounded, size: 16, color: Colors.white38),
                    const SizedBox(width: 5),
                    Expanded(child: Text(row, style: const TextStyle(color: Colors.white70))),
                  ],
                ),
              ),
          ],
        ),
      ),
    );
  }

  Widget _pill(String label, bool on) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
      decoration: BoxDecoration(
        borderRadius: BorderRadius.circular(99),
        border: Border.all(color: on ? const Color(0xFF55D6FF) : Colors.white24),
      ),
      child: Text(label, style: TextStyle(fontSize: 11, color: on ? const Color(0xFF55D6FF) : Colors.white54)),
    );
  }
}
