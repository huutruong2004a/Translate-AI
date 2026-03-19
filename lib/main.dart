import 'dart:io';
import 'dart:async';
import 'dart:convert';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:http/http.dart' as http;
import 'settings_page.dart';

const EventChannel _eventChannel = EventChannel('com.example.translate/event');
const MethodChannel _methodChannel = MethodChannel('com.example.translate/method');

class OcrBlock {
  final String text;
  final double left;
  final double top;
  final double width;
  final double height;
  final int bgColor;
  final int textColor;
  final double fontSize;
  final bool isVertical;
  String? translatedText;

  OcrBlock({
    required this.text, required this.left, required this.top, required this.width, required this.height,
    required this.bgColor, required this.textColor, required this.fontSize, required this.isVertical,
    this.translatedText,
  });

  factory OcrBlock.fromMap(Map m) => OcrBlock(
    text: m['text'] ?? '',
    left: (m['left'] ?? 0).toDouble(), top: (m['top'] ?? 0).toDouble(),
    width: (m['width'] ?? 100).toDouble(), height: (m['height'] ?? 30).toDouble(),
    bgColor: m['bg_color'] ?? 0xFF000000, textColor: m['text_color'] ?? 0xFFFFFFFF,
    fontSize: (m['font_size'] ?? 20).toDouble(),
    isVertical: m['is_vertical'] ?? false,
  );
}

void main() => runApp(const MyApp());

class MyApp extends StatelessWidget {
  const MyApp({super.key});
  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      title: 'Screen Translator',
      debugShowCheckedModeBanner: false,
      theme: ThemeData.dark().copyWith(
          scaffoldBackgroundColor: Colors.transparent,
          colorScheme: const ColorScheme.dark(primary: Colors.deepPurpleAccent)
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
  bool isServiceRunning = false;
  StreamSubscription? _eventSub;
  final Map<String, String> _translationCache = {};

  bool _isTranslating = false;
  DateTime _lastRequestTime = DateTime.now();

  bool _isQuotaExceeded = false;
  Timer? _quotaResetTimer;
  final String _loadingPlaceholder = "...";
  final http.Client _client = http.Client();

  int _currentImgW = 0;
  int _currentImgH = 0;

  @override
  void dispose() {
    _client.close();
    super.dispose();
  }

  Future<void> _startService() async {
    try {
      if (Platform.isAndroid) {
        await _methodChannel.invokeMethod('startCapture');
        _eventSub = _eventChannel.receiveBroadcastStream().listen((dynamic event) {
          if (event is String) {
            _handleOcrResult(event);
          }
        });
      }
      setState(() => isServiceRunning = true);
    } on PlatformException catch (e) {
      print('Lỗi khởi động: ${e.message}');
    }
  }

  void _handleOcrResult(String jsonString) {
    try {
      final Map<String, dynamic> data = jsonDecode(jsonString);

      _currentImgW = data['img_w'] ?? 0;
      _currentImgH = data['img_h'] ?? 0;

      final List<dynamic> blocksJson = data['blocks'] as List<dynamic>? ?? [];

      print("Flutter: Nhận ${blocksJson.length} blocks từ Android. (Img: $_currentImgW x $_currentImgH)");

      if (blocksJson.isEmpty) {
        _sendToNativeOverlay([]);
        return;
      }

      final blocks = blocksJson.map((e) => OcrBlock.fromMap(e as Map)).toList();

      _showImmediateOverlay(blocks);
      _smartTranslate(blocks);

    } catch (e) {
      print("Lỗi Flutter Handle OCR: $e");
    }
  }

  void _showImmediateOverlay(List<OcrBlock> blocks) {
    for (var block in blocks) {
      if (_translationCache.containsKey(block.text)) {
        block.translatedText = _translationCache[block.text];
      } else {
        block.translatedText = _loadingPlaceholder;
      }
    }
    _sendToNativeOverlay(blocks);
  }

  Future<void> _sendToNativeOverlay(List<OcrBlock> blocks) async {
    List<Map<String, dynamic>> blocksToSend = [];
    for (var block in blocks) {
      blocksToSend.add({
        "text": block.text,
        "translated_text": block.translatedText ?? block.text,
        "left": block.left, "top": block.top,
        "width": block.width, "height": block.height,
        "bg_color": block.bgColor, "text_color": block.textColor,
        "font_size": block.fontSize,
        "is_vertical": block.isVertical
      });
    }

    Map<String, dynamic> finalJson = {
      "img_w": _currentImgW,
      "img_h": _currentImgH,
      "blocks": blocksToSend
    };

    try {
      await _methodChannel.invokeMethod('updateOverlay', jsonEncode(finalJson));
    } catch (e) {
      print("Flutter Lỗi gửi Overlay: $e");
    }
  }

  Future<void> _smartTranslate(List<OcrBlock> blocks) async {
    if (_isQuotaExceeded) { print("Flutter: Hết Quota -> Bỏ qua"); return; }

    if (_isTranslating) {
      final diff = DateTime.now().difference(_lastRequestTime).inSeconds;
      if (diff > 12) {
        print("Flutter: ⚠️ Phát hiện treo dịch quá 12s -> Force Reset!");
        _isTranslating = false;
      } else {
        print("Flutter: Đang bận dịch -> Bỏ qua");
        return;
      }
    }

    List<String> textsToTranslate = [];
    Set<String> uniqueTexts = {};

    for (var block in blocks) {
      String cleanedText = block.text.trim();
      if (cleanedText.isNotEmpty &&
          !_translationCache.containsKey(cleanedText) &&
          !uniqueTexts.contains(cleanedText)) {
        uniqueTexts.add(cleanedText);
        textsToTranslate.add(cleanedText);
      }
    }

    if (textsToTranslate.isEmpty) {
      print("Flutter: Full Cache -> Hiển thị ngay");
      _updateOverlayWithCache(blocks);
      return;
    }

    _isTranslating = true;
    _lastRequestTime = DateTime.now();

    try {
      print("Flutter: Bắt đầu dịch ${textsToTranslate.length} câu...");

      List<String> translatedList = await _callGeminiBatch(textsToTranslate);

      if (translatedList.isEmpty) {
        print("Flutter: API trả về rỗng (Lỗi mạng/Parse) -> Giữ nguyên ...");
        return;
      }

      if (_translationCache.length > 500) {
        final keysToRemove = _translationCache.keys.take(100).toList();
        for (var key in keysToRemove) _translationCache.remove(key);
      }

      int limit = translatedList.length < textsToTranslate.length ? translatedList.length : textsToTranslate.length;
      for (int i = 0; i < limit; i++) {
        _translationCache[textsToTranslate[i]] = translatedList[i];
      }

      print("Flutter: Dịch thành công -> Update Overlay");
      _updateOverlayWithCache(blocks);

    } catch (e) {
      print("Lỗi quá trình dịch: $e");
    } finally {
      _isTranslating = false;
    }
  }

  void _updateOverlayWithCache(List<OcrBlock> blocks) {
    for (var block in blocks) {
      if (_translationCache.containsKey(block.text)) {
        block.translatedText = _translationCache[block.text];
      }
    }
    _sendToNativeOverlay(blocks);
  }

  Future<List<String>> _callGeminiBatch(List<String> texts) async {
    const secureStorage = FlutterSecureStorage();
    final prefs = await SharedPreferences.getInstance();
    final apiKey = await secureStorage.read(key: 'gemini_api_key');
    final apiUrl = prefs.getString('gemini_api_url') ?? "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:generateContent";

    final targetLang = prefs.getString('target_lang') ?? 'Vietnamese';
    final sourceLang = prefs.getString('source_lang') ?? 'Auto Detect';
    final genre = prefs.getString('translation_genre') ?? '';

    if (apiKey == null || apiKey.isEmpty) {
      print("Flutter: Lỗi - Chưa nhập API Key");
      return [];
    }

    final jsonInput = jsonEncode(texts);
    final prompt = """
    You are a professional translator.
    Context: $genre.
    TASK: Translate the following JSON array of texts from $sourceLang to $targetLang.
    
    RULES:
    1. OUTPUT MUST BE IN $targetLang ONLY. Do NOT output original text.
    2. Output strictly a JSON Array of Strings.
    3. Maintain the original order.
    4. If a text is a name, transliterate it to $targetLang.
    5. NO Markdown code blocks. NO explanations.
    
    Input JSON:
    $jsonInput
    """;

    final url = Uri.parse("$apiUrl?key=$apiKey");
    final jsonBody = jsonEncode({ "contents": [{"parts": [{"text": prompt}]}], "generationConfig": {"responseMimeType": "application/json"} });
    List<int> bodyBytes = utf8.encode(jsonBody);

    try {
      var request = http.Request('POST', url);
      request.headers['Content-Type'] = 'application/json';
      request.headers['Content-Length'] = bodyBytes.length.toString();
      request.bodyBytes = bodyBytes;

      var streamedResponse = await _client.send(request).timeout(const Duration(seconds: 10));
      var response = await http.Response.fromStream(streamedResponse);

      print("Flutter: API Status Code: ${response.statusCode}");

      if (response.statusCode == 200) {
        final decoded = utf8.decode(response.bodyBytes);
        final jsonResp = jsonDecode(decoded);

        try {
          String rawText = jsonResp['candidates'][0]['content']['parts'][0]['text'];

          // --- LOGIC LÀM SẠCH JSON NÂNG CAO ---

          // 1. Xóa Markdown
          rawText = rawText.replaceAll(RegExp(r'```json|```'), '').trim();

          // 2. Tìm cặp ngoặc vuông [...]
          int startIndex = rawText.indexOf('[');
          int endIndex = rawText.lastIndexOf(']');
          if (startIndex != -1 && endIndex != -1) {
            rawText = rawText.substring(startIndex, endIndex + 1);
          }

          // 3. XÓA DẤU PHẨY THỪA (Cuối mảng) - Nguyên nhân gây lỗi FormatException
          // Regex này tìm: dấu phẩy, theo sau là khoảng trắng/xuống dòng, rồi đến dấu đóng ngoặc vuông
          rawText = rawText.replaceAll(RegExp(r',(\s*)]'), ']');

          List<dynamic> parsedList = jsonDecode(rawText);
          return parsedList.map((e) => e.toString()).toList();
        } catch (parseError) {
          print("Flutter: Lỗi Parse JSON (Sẽ dùng Regex Fallback): $parseError");

          // Fallback Regex
          List<String> fallbackList = [];
          RegExp reg = RegExp(r'"((?:[^"\\]|\\.)*)"');
          // Quét trên rawText gốc của candidates để chắc ăn
          String originalText = jsonResp['candidates'][0]['content']['parts'][0]['text'];
          for (var match in reg.allMatches(originalText)) {
            String val = match.group(1) ?? "";
            val = val.replaceAll(r'\"', '"').replaceAll(r'\\', '\\');
            fallbackList.add(val);
          }
          print("Flutter: Đã vớt được ${fallbackList.length} câu bằng Regex.");
          return fallbackList;
        }

      } else if (response.statusCode == 429) {
        print("Flutter: Hết Quota (429)");
        setState(() => _isQuotaExceeded = true);
        _quotaResetTimer?.cancel();
        _quotaResetTimer = Timer(const Duration(seconds: 60), () => setState(() => _isQuotaExceeded = false));
        return [];
      }
      return [];
    } catch (e) {
      print("Flutter: Lỗi mạng/Timeout: $e");
      return [];
    }
  }

  Future<void> _stopService() async {
    try {
      if (Platform.isAndroid) {
        await _methodChannel.invokeMethod('stopCapture');
        await _eventSub?.cancel();
        _eventSub = null;
        _translationCache.clear();
        await _methodChannel.invokeMethod('updateOverlay', jsonEncode({"blocks": []}));
      }
      setState(() => isServiceRunning = false);
    } catch (e) {}
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: isServiceRunning ? null : AppBar(title: Text(widget.title), actions: [IconButton(icon: const Icon(Icons.settings), onPressed: () => Navigator.of(context).push(MaterialPageRoute(builder: (_) => const SettingsPage())))]),
      body: Stack(
        children: [
          if (!isServiceRunning) const Center(child: Text("Nhấn Play để bắt đầu.", style: TextStyle(fontSize: 16, color: Colors.white))),
          if (_isQuotaExceeded && isServiceRunning) Positioned(top: 40, left: 20, right: 20, child: Container(padding: const EdgeInsets.all(10), decoration: BoxDecoration(color: Colors.redAccent, borderRadius: BorderRadius.circular(8)), child: const Text("Hết Quota miễn phí. Đang chờ 60s...", style: TextStyle(color: Colors.white), textAlign: TextAlign.center))),
        ],
      ),
      floatingActionButton: FloatingActionButton(
        onPressed: () => isServiceRunning ? _stopService() : _startService(),
        backgroundColor: isServiceRunning ? Colors.red : Colors.green,
        child: Icon(isServiceRunning ? Icons.stop : Icons.play_arrow),
      ),
    );
  }
}