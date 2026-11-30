import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:speech_to_text/speech_to_text.dart' as stt;
import 'package:flutter_tts/flutter_tts.dart';
import 'package:permission_handler/permission_handler.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:http/http.dart' as http;

void main() => runApp(const JarvisApp());

class NativeBridge {
  static const MethodChannel _ch = MethodChannel('com.faishal.jarvis/control');
  static Future<dynamic> call(String method, [dynamic args]) => _ch.invokeMethod(method, args);
}

class JarvisApp extends StatelessWidget {
  const JarvisApp({super.key});
  @override
  Widget build(BuildContext context) => MaterialApp(
    debugShowCheckedModeBanner: false, title: 'JARVIS',
    theme: ThemeData.dark(useMaterial3: true), home: const JarvisHome(),
  );
}

class JarvisHome extends StatefulWidget {
  const JarvisHome({super.key});
  @override State<JarvisHome> createState() => _JarvisHomeState();
}

class _JarvisHomeState extends State<JarvisHome> {
  final speech = stt.SpeechToText();
  final tts = FlutterTts();
  final command = TextEditingController();
  bool listening=false, busy=false, accessibility=false, wakeEnabled=false;
  String status='READY', last='';

  @override
  void initState() {
    super.initState();
    NativeBridge._ch.setMethodCallHandler((call) async {
      if (call.method == 'wakeCommand') {
        final text = (call.arguments ?? '').toString().trim();
        if (text.isNotEmpty) await _run(text);
      }
    });
    _refreshAccessibility();
    _setupVoice();
  }

  Future<void> _setupVoice() async {
    try {
      await tts.setLanguage('en-IN');
      await tts.setSpeechRate(.48);
      await tts.setPitch(.94);
      final voices = await tts.getVoices;
      if (voices is List) {
        for (final v in voices) {
          if (v is Map) {
            final name = (v['name'] ?? '').toString().toLowerCase();
            final locale = (v['locale'] ?? '').toString().toLowerCase();
            if (locale.startsWith('en') && (name.contains('male') || name.contains('man'))) {
              await tts.setVoice({'name': v['name'], 'locale': v['locale']});
              break;
            }
          }
        }
      }
    } catch (_) {}
  }

  Future<void> _refreshAccessibility() async {
    try {
      final v=await NativeBridge.call('isAccessibilityEnabled');
      setState(()=>accessibility=v==true);
      if (v==true) await _startWake();
    } catch (_) {}
  }

  Future<void> _startWake() async {
    try {
      final mic = await Permission.microphone.request();
      if (!mic.isGranted) return;
      if (await Permission.notification.isDenied) await Permission.notification.request();
      await NativeBridge.call('startWakeService');
      if (mounted) setState(() => wakeEnabled=true);
    } catch (_) {}
  }

  Future<void> _say(String s) async {
    await tts.setLanguage('en-IN');
    await tts.setSpeechRate(.48);
    await tts.setPitch(.94);
    await tts.speak(s);
  }

  Future<void> _listen() async {
    if (listening) { await speech.stop(); setState(()=>listening=false); return; }
    final ok=await speech.initialize(
      onStatus: (s)=>setState(()=>listening=s=='listening'),
      onError: (_) => setState(()=>listening=false),
    );
    if (!ok) { _say('Speech recognition available nahi hai.'); return; }
    setState(()=>listening=true);
    await speech.listen(localeId:'en_IN', onResult:(r){
      setState(()=>command.text=r.recognizedWords);
      if (r.finalResult) { setState(()=>listening=false); _run(command.text); }
    });
  }

  Future<void> _run(String text) async {
    if (text.trim().isEmpty) return;
    setState((){busy=true; status='THINKING'; last=text;});
    try {
      final action=await _parse(text);
      setState(()=>status='EXECUTING');
      final result=await NativeBridge.call('executeActions', jsonEncode(action));
      final msg=(result is String && result.isNotEmpty) ? result : 'Done.';
      setState(()=>status='DONE');
      await _say(msg);
    } catch(e) {
      setState(()=>status='ERROR');
      await _say('I could not complete that command.');
    } finally { setState(()=>busy=false); }
  }

  Future<Map<String,dynamic>> _parse(String text) async {
    final t=text.toLowerCase().trim();
    String? app;
    if (t.contains('chrome')) app='com.android.chrome';
    else if (t.contains('youtube')) app='com.google.android.youtube';
    else if (t.contains('instagram')) app='com.instagram.android';
    else if (t.contains('whatsapp')) app='com.whatsapp';
    else if (t.contains('settings')) app='com.android.settings';

    if (app != null && (t.contains('open') || t.contains('khol') || t.contains('launch'))) return {'actions':[{'type':'open_app','package':app}]};
    if (t.contains('back') || t.contains('peeche')) return {'actions':[{'type':'back'}]};
    if (t.contains('home')) return {'actions':[{'type':'home'}]};
    if (t.contains('scroll') && (t.contains('down') || t.contains('neeche'))) return {'actions':[{'type':'scroll','direction':'down'}]};
    if (t.contains('scroll') && (t.contains('up') || t.contains('upar'))) return {'actions':[{'type':'scroll','direction':'up'}]};
    final m=RegExp(r'(?:type|likho|likh do|message)\s+(.+)',caseSensitive:false).firstMatch(text);
    if (m != null) return {'actions':[{'type':'type_text','text':m.group(1)}]};
    final prefs=await SharedPreferences.getInstance();
    final endpoint=prefs.getString('ai_endpoint'), key=prefs.getString('ai_key');
    if (endpoint != null && endpoint.isNotEmpty) {
      final headers={'Content-Type':'application/json', if(key!=null && key.isNotEmpty)'Authorization':'Bearer $key'};
      final r=await http.post(Uri.parse(endpoint),headers:headers,body:jsonEncode({'command':text,'response_format':'jarvis_actions'})).timeout(const Duration(seconds:20));
      if(r.statusCode>=200 && r.statusCode<300) return Map<String,dynamic>.from(jsonDecode(r.body));
    }
    throw Exception('Unsupported command');
  }

  @override
  Widget build(BuildContext context) => Scaffold(
    backgroundColor: const Color(0xFF05070B),
    appBar: AppBar(title: const Text('JARVIS'), backgroundColor: Colors.transparent,
      actions:[IconButton(onPressed:_openSettings,icon:const Icon(Icons.settings))]),
    body: Padding(padding:const EdgeInsets.all(20),child:Column(children:[
      const Spacer(),
      Text(status,style:TextStyle(color:status=='ERROR'?Colors.redAccent:Colors.cyanAccent,fontWeight:FontWeight.bold,letterSpacing:3)),
      const SizedBox(height:18),
      Container(width:150,height:150,decoration:BoxDecoration(shape:BoxShape.circle,border:Border.all(color:Colors.cyanAccent,width:2),boxShadow:[BoxShadow(color:Colors.cyanAccent.withOpacity(.25),blurRadius:35)]),
        child:Icon(listening?Icons.mic:Icons.memory,size:62,color:Colors.cyanAccent)),
      const SizedBox(height:28),
      Text(last.isEmpty?'How can I help you?':last,textAlign:TextAlign.center,style:const TextStyle(fontSize:18)),
      const SizedBox(height:20),
      TextField(controller:command,onSubmitted:_run,decoration:InputDecoration(hintText:'Type a command...',suffixIcon:IconButton(onPressed:busy?null:()=>_run(command.text),icon:const Icon(Icons.send)),border:const OutlineInputBorder())),
      const SizedBox(height:14),
      SizedBox(width:double.infinity,height:52,child:FilledButton.icon(onPressed:busy?null:_listen,icon:Icon(listening?Icons.stop:Icons.mic),label:Text(listening?'STOP LISTENING':'TALK TO JARVIS'))),
      const SizedBox(height:12),
      Text(accessibility?'ACCESSIBILITY: ENABLED':'ACCESSIBILITY: DISABLED',style:TextStyle(fontSize:12,color:accessibility?Colors.greenAccent:Colors.orangeAccent)),
      if (wakeEnabled) const Padding(padding:EdgeInsets.only(top:6),child:Text('WAKE WORD: ON',style:TextStyle(fontSize:11,color:Colors.cyanAccent))),
      const Spacer(),
    ])),
  );

  Future<void> _openSettings() async {
    final p=await SharedPreferences.getInstance();
    final endpoint=TextEditingController(text:p.getString('ai_endpoint')??'');
    final key=TextEditingController(text:p.getString('ai_key')??'');
    final accessKey=TextEditingController();
    try {
      accessKey.text=(await NativeBridge.call('getPorcupineAccessKey') ?? '').toString();
    } catch (_) {}
    if(!mounted)return;
    showDialog(context:context,builder:(c)=>AlertDialog(
      title:const Text('JARVIS Settings'),
      content:SingleChildScrollView(child:Column(children:[
        TextField(controller:endpoint,decoration:const InputDecoration(labelText:'AI endpoint')),
        TextField(controller:key,obscureText:true,decoration:const InputDecoration(labelText:'AI API key')),
        TextField(controller:accessKey,obscureText:true,decoration:const InputDecoration(labelText:'Picovoice AccessKey (wake word)')),
        const SizedBox(height:16),
        const Text('Accessibility permission is required for phone UI automation.')
      ])),
      actions:[
        TextButton(onPressed:() async {await NativeBridge.call('openAccessibilitySettings');},child:const Text('Accessibility')),
        TextButton(onPressed:() async {
          await p.setString('ai_endpoint',endpoint.text.trim());
          await p.setString('ai_key',key.text.trim());
          await NativeBridge.call('setPorcupineAccessKey', accessKey.text.trim());
          await NativeBridge.call('startWakeService');
          if(c.mounted)Navigator.pop(c);
        },child:const Text('SAVE'))
      ]));
  }
}
