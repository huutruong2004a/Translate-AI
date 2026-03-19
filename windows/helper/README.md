Windows helper (stub)

This folder should contain the C# WPF helper application that:

- Hosts a WebSocket server (e.g., ws://127.0.0.1:9876)
- Captures screen regions and runs OCR (Tesseract recommended)
- Sends OCR results as JSON to connected Flutter app

Suggested NuGet packages:

- Tesseract
- WebSocketSharp-netstandard

Usage:

- Build the WPF app as Release and copy the output to `windows/helper/` in the Flutter project.
- The Flutter app will try to start `helper.exe` and connect to `ws://127.0.0.1:9876`.

See `run_helper.bat` for a simple launcher.
