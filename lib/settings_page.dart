import 'package:flutter/material.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:shared_preferences/shared_preferences.dart';

class SettingsPage extends StatefulWidget {
  const SettingsPage({super.key});

  @override
  State<SettingsPage> createState() => _SettingsPageState();
}

class _SettingsPageState extends State<SettingsPage> {
  final TextEditingController _geminiKeyController = TextEditingController();
  final TextEditingController _genreController = TextEditingController();
  final TextEditingController _geminiUrlController = TextEditingController();
  final TextEditingController _customModelController = TextEditingController();

  final _secureStorage = const FlutterSecureStorage();
  bool _loading = true;
  bool _isCustomModel = false;

  String _appLang = 'vi';
  String _targetLang = 'Vietnamese';
  String _sourceLang = 'Auto Detect';

  final List<String> _targetLanguages = [
    'Vietnamese', 'English', 'Japanese', 'Chinese (Simplified)',
    'Korean', 'French', 'Spanish', 'Russian', 'German'
  ];

  final List<String> _sourceLanguages = [
    'Auto Detect', 'English', 'Japanese', 'Chinese (Simplified)', 'Korean', 'Vietnamese'
  ];

  // --- DANH SÁCH MODEL ĐẦY ĐỦ (Đã thêm EXP và loại bỏ PRO) ---
  final List<String> _models = [
    'gemini-2.5-flash-lite',             // Mặc định, Ổn định
    'gemini-2.5-flash',                  // Thông minh hơn (Cần timeout 60s)
    'gemini-2.0-flash',                  // Bản 2.0 Flash chuẩn
    'gemini-2.0-flash-lite-preview-02-05', // Bản 2.0 Lite
    'Tự nhập model khác...',
  ];

  String _selectedModel = 'gemini-2.5-flash-lite';

  final Map<String, Map<String, String>> _langNames = {
    'Vietnamese': {'vi': 'Tiếng Việt', 'en': 'Vietnamese'},
    'English': {'vi': 'Tiếng Anh', 'en': 'English'},
    'Japanese': {'vi': 'Tiếng Nhật', 'en': 'Japanese'},
    'Chinese (Simplified)': {'vi': 'Tiếng Trung (Giản thể)', 'en': 'Chinese'},
    'Korean': {'vi': 'Tiếng Hàn', 'en': 'Korean'},
    'French': {'vi': 'Tiếng Pháp', 'en': 'French'},
    'Spanish': {'vi': 'Tiếng Tây Ban Nha', 'en': 'Spanish'},
    'Russian': {'vi': 'Tiếng Nga', 'en': 'Russian'},
    'German': {'vi': 'Tiếng Đức', 'en': 'German'},
    'Auto Detect': {'vi': 'Tự động nhận diện', 'en': 'Auto Detect'},
  };

  String _getLangName(String code) {
    return _langNames[code]?[_appLang] ?? code;
  }

  final Map<String, Map<String, String>> _locales = {
    'vi': {
      'title': 'Cài đặt',
      'ui_lang': 'Ngôn ngữ Ứng dụng',
      'api_key': 'Gemini API Key',
      'model': 'Chọn Mô hình AI',
      'source_lang': 'Dịch TỪ',
      'target_lang': 'Dịch SANG',
      'context_label': 'Bối cảnh / Thể loại',
      'context_hint': 'VD: Game kiếm hiệp, Phim Sci-fi...',
      'save': 'Lưu Cài Đặt',
      'clear': 'Xóa Dữ Liệu',
      'msg_saved': 'Đã lưu thành công!',
      'msg_cleared': 'Đã xóa dữ liệu.',
    },
    'en': {
      'title': 'Settings',
      'ui_lang': 'App Language',
      'api_key': 'Gemini API Key',
      'model': 'AI Model',
      'source_lang': 'Translate FROM',
      'target_lang': 'Translate TO',
      'context_label': 'Context / Genre',
      'context_hint': 'E.g., RPG Game, Sci-fi Movie...',
      'save': 'Save Settings',
      'clear': 'Clear Data',
      'msg_saved': 'Settings saved!',
      'msg_cleared': 'Data cleared.',
    }
  };

  String t(String key) => _locales[_appLang]?[key] ?? key;

  @override
  void initState() {
    super.initState();
    _loadSettings();
  }

  Future<void> _loadSettings() async {
    final gemini = await _secureStorage.read(key: 'gemini_api_key') ?? '';
    final prefs = await SharedPreferences.getInstance();

    final geminiUrl = prefs.getString('gemini_api_url') ??
        'https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:generateContent';
    final genre = prefs.getString('translation_genre') ?? '';
    final savedModel = prefs.getString('selected_model') ?? 'gemini-2.5-flash-lite';

    _appLang = prefs.getString('app_lang') ?? 'vi';
    _targetLang = prefs.getString('target_lang') ?? 'Vietnamese';
    _sourceLang = prefs.getString('source_lang') ?? 'Auto Detect';

    _geminiKeyController.text = gemini;
    _geminiUrlController.text = geminiUrl;
    _genreController.text = genre;

    if (_models.contains(savedModel)) {
      _selectedModel = savedModel;
      _isCustomModel = false;
    } else {
      _selectedModel = 'Tự nhập model khác...';
      _customModelController.text = savedModel;
      _isCustomModel = true;
    }

    setState(() => _loading = false);
  }

  void _updateUrl(String modelName) {
    if (modelName.trim().isEmpty) return;
    String url = 'https://generativelanguage.googleapis.com/v1beta/models/$modelName:generateContent';
    _geminiUrlController.text = url;
  }

  void _onModelChanged(String? newValue) {
    if (newValue == null) return;
    setState(() {
      _selectedModel = newValue;
      if (newValue == 'Tự nhập model khác...') {
        _isCustomModel = true;
      } else {
        _isCustomModel = false;
        _updateUrl(newValue);
      }
    });
  }

  void _updateUrlFromCustomModel(String customName) {
    _updateUrl(customName);
  }

  Future<void> _saveSettings() async {
    await _secureStorage.write(key: 'gemini_api_key', value: _geminiKeyController.text.trim());
    final prefs = await SharedPreferences.getInstance();

    String finalModelName = _selectedModel;
    if (_isCustomModel) {
      finalModelName = _customModelController.text.trim();
      if (finalModelName.isNotEmpty) {
        _updateUrl(finalModelName);
      }
    }

    await prefs.setString('selected_model', finalModelName);
    await prefs.setString('gemini_api_url', _geminiUrlController.text.trim());
    await prefs.setString('translation_genre', _genreController.text.trim());
    await prefs.setString('app_lang', _appLang);
    await prefs.setString('target_lang', _targetLang);
    await prefs.setString('source_lang', _sourceLang);

    if (mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(t('msg_saved'))));
    }
  }

  Future<void> _clearKeys() async {
    await _secureStorage.delete(key: 'gemini_api_key');
    final prefs = await SharedPreferences.getInstance();
    await prefs.clear();

    _geminiKeyController.clear();
    _genreController.clear();
    _customModelController.clear();

    setState(() {
      _appLang = 'vi';
      _targetLang = 'Vietnamese';
      _sourceLang = 'Auto Detect';
      _onModelChanged('gemini-2.5-flash-lite');
    });

    if (mounted) {
      ScaffoldMessenger.of(context).showSnackBar(SnackBar(content: Text(t('msg_cleared'))));
    }
  }

  Widget _buildLabel(String text) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 8.0),
      child: Text(text, style: const TextStyle(fontWeight: FontWeight.bold, fontSize: 16, color: Colors.black87)),
    );
  }

  @override
  Widget build(BuildContext context) {
    final inputDecoration = InputDecoration(
      border: const OutlineInputBorder(),
      filled: true, fillColor: Colors.grey[100],
      labelStyle: const TextStyle(color: Colors.black87),
      hintStyle: const TextStyle(color: Colors.black38),
      contentPadding: const EdgeInsets.symmetric(horizontal: 12, vertical: 14),
    );

    return Scaffold(
      backgroundColor: Colors.white,
      appBar: AppBar(
        title: Text(t('title'), style: const TextStyle(color: Colors.black)),
        backgroundColor: Colors.white,
        foregroundColor: Colors.black,
        elevation: 0.5,
      ),
      body: _loading ? const Center(child: CircularProgressIndicator()) : SingleChildScrollView(
        padding: const EdgeInsets.all(16.0),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            _buildLabel(t('ui_lang')),
            DropdownButtonFormField<String>(
              value: _appLang,
              decoration: inputDecoration,
              dropdownColor: Colors.white,
              items: const [
                DropdownMenuItem(value: 'vi', child: Text('Tiếng Việt', style: TextStyle(color: Colors.black))),
                DropdownMenuItem(value: 'en', child: Text('English', style: TextStyle(color: Colors.black))),
              ],
              onChanged: (val) => setState(() => _appLang = val!),
            ),
            const SizedBox(height: 20),

            _buildLabel(t('api_key')),
            TextField(
              controller: _geminiKeyController,
              decoration: inputDecoration.copyWith(hintText: 'AIza...'),
              style: const TextStyle(color: Colors.black),
              obscureText: true,
            ),
            const SizedBox(height: 20),

            _buildLabel(t('model')),
            DropdownButtonFormField<String>(
              value: _selectedModel,
              decoration: inputDecoration,
              dropdownColor: Colors.white,
              isExpanded: true,
              items: _models.map((model) => DropdownMenuItem(value: model, child: Text(model, overflow: TextOverflow.ellipsis, style: const TextStyle(color: Colors.black)))).toList(),
              onChanged: _onModelChanged,
            ),
            if (_isCustomModel) ...[
              const SizedBox(height: 10),
              TextField(
                controller: _customModelController,
                onChanged: _updateUrlFromCustomModel,
                decoration: inputDecoration.copyWith(hintText: 'Nhập tên model...'),
                style: const TextStyle(color: Colors.black),
              ),
            ],
            const SizedBox(height: 20),

            const Text("URL API (Tự động tạo)", style: TextStyle(fontWeight: FontWeight.bold, color: Colors.black)),
            const SizedBox(height: 8),
            TextField(
              controller: _geminiUrlController,
              readOnly: true,
              decoration: inputDecoration.copyWith(fillColor: Colors.grey[200]),
              style: const TextStyle(color: Colors.grey),
            ),
            const SizedBox(height: 20),

            Row(
              children: [
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      _buildLabel(t('source_lang')),
                      DropdownButtonFormField<String>(
                        value: _sourceLang,
                        decoration: inputDecoration,
                        dropdownColor: Colors.white,
                        isExpanded: true,
                        items: _sourceLanguages.map((lang) => DropdownMenuItem(
                            value: lang,
                            child: Text(_getLangName(lang), overflow: TextOverflow.ellipsis, style: const TextStyle(color: Colors.black, fontSize: 14))
                        )).toList(),
                        onChanged: (val) => setState(() => _sourceLang = val!),
                      ),
                    ],
                  ),
                ),
                const SizedBox(width: 10),
                const Icon(Icons.arrow_forward, color: Colors.grey),
                const SizedBox(width: 10),
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      _buildLabel(t('target_lang')),
                      DropdownButtonFormField<String>(
                        value: _targetLang,
                        decoration: inputDecoration,
                        dropdownColor: Colors.white,
                        isExpanded: true,
                        items: _targetLanguages.map((lang) => DropdownMenuItem(
                            value: lang,
                            child: Text(_getLangName(lang), overflow: TextOverflow.ellipsis, style: const TextStyle(color: Colors.black, fontSize: 14))
                        )).toList(),
                        onChanged: (val) => setState(() => _targetLang = val!),
                      ),
                    ],
                  ),
                ),
              ],
            ),
            const SizedBox(height: 20),

            _buildLabel(t('context_label')),
            TextField(
              controller: _genreController,
              decoration: inputDecoration.copyWith(hintText: t('context_hint')),
              style: const TextStyle(color: Colors.black),
            ),

            const SizedBox(height: 30),

            SizedBox(
              width: double.infinity,
              height: 50,
              child: ElevatedButton.icon(
                onPressed: _saveSettings,
                icon: const Icon(Icons.save),
                label: Text(t('save')),
                style: ElevatedButton.styleFrom(backgroundColor: Colors.deepPurple, foregroundColor: Colors.white),
              ),
            ),
            const SizedBox(height: 15),
            Center(child: TextButton(onPressed: _clearKeys, child: Text(t('clear'), style: const TextStyle(color: Colors.red)))),
          ],
        ),
      ),
    );
  }
}