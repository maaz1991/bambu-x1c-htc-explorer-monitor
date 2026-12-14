Set WshShell = CreateObject("WScript.Shell")
WshShell.CurrentDirectory = "C:\Users\Maaz\x1c-htc-dashboard"
WshShell.Run """C:\Users\Maaz\x1c-htc-dashboard\.venv\Scripts\pythonw.exe"" ""C:\Users\Maaz\x1c-htc-dashboard\server.py""", 0, False
