// PcPanel - a native Win32 control panel for the Android tools in this repo.
// It drives adb: list the device, send an SMS through the SendSms gateway,
// type text through the PcType keyboard, and run adb shell commands.
//
// No external libraries: Win32 + common controls + Winsock only.

#define WIN32_LEAN_AND_MEAN
#include <winsock2.h>
#include <ws2tcpip.h>
#include <windows.h>
#include <commctrl.h>
#include <commdlg.h>
#include <shlwapi.h>

#include <string>
#include <vector>
#include <functional>
#include <thread>

#pragma comment(lib, "ws2_32.lib")
#pragma comment(lib, "comctl32.lib")
#pragma comment(lib, "comdlg32.lib")
#pragma comment(lib, "shlwapi.lib")
// Use the v6 common controls so the window looks modern and tabs render.
#pragma comment(linker, "/manifestdependency:\"type='win32' name='Microsoft.Windows.Common-Controls' version='6.0.0.0' processorArchitecture='*' publicKeyToken='6595b64144ccf1df' language='*'\"")

// Ports the Android apps listen on (reached through `adb forward`).
static const int SMS_PORT = 8100;
static const int TYPE_PORT = 8099;

// Control IDs.
enum {
    IDC_ADBPATH = 1001, IDC_BROWSE, IDC_REFRESH, IDC_DEVICES, IDC_TABS,
    IDC_SMS_NUM, IDC_SMS_MSG, IDC_SMS_SEND,
    IDC_TYPE_TEXT, IDC_TYPE_ENTER, IDC_TYPE_SEND,
    IDC_SH_CMD, IDC_SH_RUN, IDC_SH_OUT,
    IDC_STATUS,
};
#define WM_APP_DONE (WM_APP + 1)

// Where results of a background task are shown.
enum Sink { SINK_STATUS, SINK_SHELL, SINK_DEVICES };

static HWND g_hwnd = nullptr;
static HFONT g_font = nullptr;
static std::vector<HWND> g_pageSms, g_pageType, g_pageShell;

// ---------------------------------------------------------------- text helpers

static std::wstring widen(const std::string& s, UINT cp = CP_UTF8) {
    if (s.empty()) return L"";
    int n = MultiByteToWideChar(cp, 0, s.data(), (int)s.size(), nullptr, 0);
    std::wstring w(n, L'\0');
    MultiByteToWideChar(cp, 0, s.data(), (int)s.size(), &w[0], n);
    return w;
}

static std::string narrow(const std::wstring& w, UINT cp = CP_UTF8) {
    if (w.empty()) return "";
    int n = WideCharToMultiByte(cp, 0, w.data(), (int)w.size(), nullptr, 0, nullptr, nullptr);
    std::string s(n, '\0');
    WideCharToMultiByte(cp, 0, w.data(), (int)w.size(), &s[0], n, nullptr, nullptr);
    return s;
}

static std::wstring getText(HWND h) {
    int n = GetWindowTextLengthW(h);
    std::wstring w(n, L'\0');
    if (n) GetWindowTextW(h, &w[0], n + 1);
    return w;
}

static void setText(HWND h, const std::wstring& s) { SetWindowTextW(h, s.c_str()); }

static std::wstring trim(std::wstring s) {
    size_t a = s.find_first_not_of(L" \t\r\n");
    size_t b = s.find_last_not_of(L" \t\r\n");
    return a == std::wstring::npos ? L"" : s.substr(a, b - a + 1);
}

// JSON-escape a UTF-8 string for the {"to","text"} request.
static std::string jsonEscape(const std::string& s) {
    std::string o;
    for (unsigned char c : s) {
        switch (c) {
            case '"':  o += "\\\""; break;
            case '\\': o += "\\\\"; break;
            case '\n': o += "\\n"; break;
            case '\r': o += "\\r"; break;
            case '\t': o += "\\t"; break;
            default:
                if (c < 0x20) { char b[8]; wsprintfA(b, "\\u%04x", c); o += b; }
                else o += (char)c;
        }
    }
    return o;
}

// ---------------------------------------------------------------- run a process

// Runs a command line, captures stdout+stderr, with a timeout. Returns false on
// failure to start; 'out' always holds whatever was captured.
static bool runProcess(const std::wstring& cmdLine, std::string& out, DWORD timeoutMs = 30000) {
    out.clear();
    SECURITY_ATTRIBUTES sa{ sizeof(sa), nullptr, TRUE };
    HANDLE rd = nullptr, wr = nullptr;
    if (!CreatePipe(&rd, &wr, &sa, 0)) return false;
    SetHandleInformation(rd, HANDLE_FLAG_INHERIT, 0);

    STARTUPINFOW si{};
    si.cb = sizeof(si);
    si.dwFlags = STARTF_USESTDHANDLES | STARTF_USESHOWWINDOW;
    si.wShowWindow = SW_HIDE;
    si.hStdOutput = wr;
    si.hStdError = wr;
    si.hStdInput = GetStdHandle(STD_INPUT_HANDLE);

    std::wstring mutableCmd = cmdLine;  // CreateProcessW may modify the buffer
    PROCESS_INFORMATION pi{};
    BOOL ok = CreateProcessW(nullptr, &mutableCmd[0], nullptr, nullptr, TRUE,
                             CREATE_NO_WINDOW, nullptr, nullptr, &si, &pi);
    CloseHandle(wr);
    if (!ok) { CloseHandle(rd); return false; }

    DWORD start = GetTickCount();
    char buf[4096];
    for (;;) {
        DWORD avail = 0;
        if (PeekNamedPipe(rd, nullptr, 0, nullptr, &avail, nullptr) && avail > 0) {
            DWORD got = 0;
            if (ReadFile(rd, buf, sizeof(buf), &got, nullptr) && got > 0) {
                out.append(buf, got);
                continue;
            }
        }
        DWORD w = WaitForSingleObject(pi.hProcess, 30);
        if (w == WAIT_OBJECT_0) {
            // Drain anything left.
            DWORD got = 0;
            while (PeekNamedPipe(rd, nullptr, 0, nullptr, &avail, nullptr) && avail > 0 &&
                   ReadFile(rd, buf, sizeof(buf), &got, nullptr) && got > 0) {
                out.append(buf, got);
            }
            break;
        }
        if (GetTickCount() - start > timeoutMs) {
            TerminateProcess(pi.hProcess, 1);
            out += "\n(timed out)";
            break;
        }
    }
    CloseHandle(rd);
    CloseHandle(pi.hThread);
    CloseHandle(pi.hProcess);
    return true;
}

// ---------------------------------------------------------------- adb helpers

static std::wstring adbExe() {
    std::wstring p = trim(getText(GetDlgItem(g_hwnd, IDC_ADBPATH)));
    return p.empty() ? L"adb" : p;
}

static std::wstring selectedSerial() {
    HWND c = GetDlgItem(g_hwnd, IDC_DEVICES);
    int i = (int)SendMessageW(c, CB_GETCURSEL, 0, 0);
    if (i <= 0) return L"";  // index 0 is "(auto)"
    int len = (int)SendMessageW(c, CB_GETLBTEXTLEN, i, 0);
    std::wstring s(len, L'\0');
    SendMessageW(c, CB_GETLBTEXT, i, (LPARAM)&s[0]);
    return trim(s);
}

// Builds:  "adb.exe" [-s serial] <args>
static std::wstring adbCmd(const std::wstring& args) {
    std::wstring cmd = L"\"" + adbExe() + L"\"";
    std::wstring serial = selectedSerial();
    if (!serial.empty()) cmd += L" -s " + serial;
    cmd += L" " + args;
    return cmd;
}

static std::string runAdb(const std::wstring& args, DWORD timeoutMs = 30000) {
    std::string out;
    if (!runProcess(adbCmd(args), out, timeoutMs)) return "Could not start adb. Check the adb path.";
    return out;
}

static bool ensureForward(int port) {
    std::string out;
    wchar_t args[64];
    wsprintfW(args, L"forward tcp:%d tcp:%d", port, port);
    return runProcess(adbCmd(args), out, 10000);
}

// ---------------------------------------------------------------- winsock

// Sends one line to 127.0.0.1:port and returns the first reply line.
static std::string tcpRequest(int port, const std::string& payload, std::string& err) {
    SOCKET s = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
    if (s == INVALID_SOCKET) { err = "socket() failed"; return ""; }

    DWORD tv = 30000;
    setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, (const char*)&tv, sizeof(tv));
    setsockopt(s, SOL_SOCKET, SO_SNDTIMEO, (const char*)&tv, sizeof(tv));

    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_port = htons((u_short)port);
    InetPtonW(AF_INET, L"127.0.0.1", &addr.sin_addr);

    if (connect(s, (sockaddr*)&addr, sizeof(addr)) != 0) {
        err = "Could not connect to the phone (did adb forward and the app's gateway start?)";
        closesocket(s);
        return "";
    }
    if (!payload.empty()) send(s, payload.data(), (int)payload.size(), 0);

    std::string reply;
    char buf[1024];
    for (;;) {
        int n = recv(s, buf, sizeof(buf), 0);
        if (n <= 0) break;
        reply.append(buf, n);
        if (reply.find('\n') != std::string::npos) break;
    }
    closesocket(s);
    if (reply.empty()) err = "No reply from the phone.";
    return reply;
}

// Extracts the "info" value from a {"ok":...,"info":"..."} reply (best effort).
static std::string jsonField(const std::string& json, const std::string& key) {
    std::string needle = "\"" + key + "\"";
    size_t k = json.find(needle);
    if (k == std::string::npos) return "";
    size_t colon = json.find(':', k + needle.size());
    if (colon == std::string::npos) return "";
    size_t i = colon + 1;
    while (i < json.size() && (json[i] == ' ' || json[i] == '\t')) i++;
    if (i < json.size() && json[i] == '"') {
        std::string v; i++;
        while (i < json.size() && json[i] != '"') {
            if (json[i] == '\\' && i + 1 < json.size()) { i++; if (json[i] == 'n') v += '\n'; else v += json[i]; }
            else v += json[i];
            i++;
        }
        return v;
    }
    size_t end = json.find_first_of(",}", i);
    return json.substr(i, end == std::string::npos ? std::string::npos : end - i);
}

// ---------------------------------------------------------------- async tasks

static void post(Sink sink, const std::wstring& text) {
    PostMessageW(g_hwnd, WM_APP_DONE, (WPARAM)sink, (LPARAM)new std::wstring(text));
}

static void runAsync(std::function<void()> fn) {
    std::thread([fn] { fn(); }).detach();
}

static void setBusy(bool busy) {
    EnableWindow(GetDlgItem(g_hwnd, IDC_SMS_SEND), !busy);
    EnableWindow(GetDlgItem(g_hwnd, IDC_TYPE_SEND), !busy);
    EnableWindow(GetDlgItem(g_hwnd, IDC_SH_RUN), !busy);
}

// ---------------------------------------------------------------- actions

static void doRefreshDevices() {
    setText(GetDlgItem(g_hwnd, IDC_STATUS), L"Listing devices\u2026");
    runAsync([] {
        std::string out = runAdb(L"devices", 10000);
        post(SINK_DEVICES, widen(out));
    });
}

static void doSendSms() {
    std::wstring num = trim(getText(GetDlgItem(g_hwnd, IDC_SMS_NUM)));
    std::wstring msg = getText(GetDlgItem(g_hwnd, IDC_SMS_MSG));
    if (num.empty() || trim(msg).empty()) {
        setText(GetDlgItem(g_hwnd, IDC_STATUS), L"Enter a number and a message.");
        return;
    }
    setBusy(true);
    setText(GetDlgItem(g_hwnd, IDC_STATUS), L"Sending SMS\u2026");
    std::string to = narrow(num), text = narrow(msg);
    runAsync([to, text] {
        ensureForward(SMS_PORT);
        std::string payload = "{\"to\":\"" + jsonEscape(to) + "\",\"text\":\"" + jsonEscape(text) + "\"}\n";
        std::string err;
        std::string reply = tcpRequest(SMS_PORT, payload, err);
        std::wstring msg;
        if (!err.empty()) msg = L"SMS: " + widen(err);
        else {
            bool ok = reply.find("\"ok\":true") != std::string::npos;
            msg = (ok ? L"SMS sent. " : L"SMS failed. ") + widen(jsonField(reply, "info"));
        }
        post(SINK_STATUS, msg);
    });
}

static void doType() {
    std::wstring text = getText(GetDlgItem(g_hwnd, IDC_TYPE_TEXT));
    bool enter = SendMessageW(GetDlgItem(g_hwnd, IDC_TYPE_ENTER), BM_GETCHECK, 0, 0) == BST_CHECKED;
    if (text.empty()) { setText(GetDlgItem(g_hwnd, IDC_STATUS), L"Type some text first."); return; }
    setBusy(true);
    setText(GetDlgItem(g_hwnd, IDC_STATUS), L"Typing to the phone\u2026");
    std::string utf8 = narrow(text);
    runAsync([utf8, enter] {
        ensureForward(TYPE_PORT);
        // Build the protocol stream: T<line> per line, N between lines (newline).
        std::string payload;
        size_t start = 0;
        bool first = true;
        while (start <= utf8.size()) {
            size_t nl = utf8.find('\n', start);
            std::string line = (nl == std::string::npos) ? utf8.substr(start) : utf8.substr(start, nl - start);
            if (!line.empty() && line.back() == '\r') line.pop_back();
            if (!first) payload += "N\n";
            payload += "T" + line + "\n";
            first = false;
            if (nl == std::string::npos) break;
            start = nl + 1;
        }
        if (enter) payload += "N\n";
        std::string err;
        tcpRequest(TYPE_PORT, payload, err);  // PcType does not reply
        post(SINK_STATUS, err.empty() ? L"Text sent to the phone." : L"Type: " + widen(err));
    });
}

static void doShell() {
    std::wstring cmd = trim(getText(GetDlgItem(g_hwnd, IDC_SH_CMD)));
    if (cmd.empty()) { setText(GetDlgItem(g_hwnd, IDC_STATUS), L"Enter a command."); return; }
    setBusy(true);
    setText(GetDlgItem(g_hwnd, IDC_STATUS), L"Running\u2026");
    // If it doesn't already start with a known adb verb, treat it as `shell <cmd>`.
    std::wstring args = cmd;
    std::wstring head = cmd.substr(0, cmd.find(L' '));
    if (head != L"shell" && head != L"devices" && head != L"install" && head != L"pull" &&
        head != L"push" && head != L"forward" && head != L"logcat" && head != L"reverse") {
        args = L"shell " + cmd;
    }
    runAsync([args] {
        std::string out = runAdb(args, 30000);
        post(SINK_SHELL, widen(out));
    });
}

// ---------------------------------------------------------------- UI

static HWND mk(const wchar_t* cls, const wchar_t* text, DWORD style, int x, int y, int w, int h, int id) {
    HWND c = CreateWindowExW(0, cls, text, WS_CHILD | WS_VISIBLE | style,
                             x, y, w, h, g_hwnd, (HMENU)(INT_PTR)id, GetModuleHandleW(nullptr), nullptr);
    if (g_font) SendMessageW(c, WM_SETFONT, (WPARAM)g_font, TRUE);
    return c;
}

static void showPage(int index) {
    for (HWND h : g_pageSms)   ShowWindow(h, index == 0 ? SW_SHOW : SW_HIDE);
    for (HWND h : g_pageType)  ShowWindow(h, index == 1 ? SW_SHOW : SW_HIDE);
    for (HWND h : g_pageShell) ShowWindow(h, index == 2 ? SW_SHOW : SW_HIDE);
}

static void createUi() {
    const DWORD edit = WS_BORDER | ES_AUTOHSCROLL;
    const DWORD medit = WS_BORDER | ES_MULTILINE | ES_AUTOVSCROLL | ES_WANTRETURN | WS_VSCROLL;

    mk(L"STATIC", L"adb path:", SS_RIGHT, 10, 14, 60, 18, 0);
    std::wstring def = L"D:\\AndroidTools\\Sdk\\platform-tools\\adb.exe";
    if (!PathFileExistsW(def.c_str())) def = L"adb";
    HWND path = mk(L"EDIT", def.c_str(), edit, 75, 11, 370, 24, IDC_ADBPATH);
    (void)path;
    mk(L"BUTTON", L"Browse\u2026", BS_PUSHBUTTON, 450, 10, 75, 26, IDC_BROWSE);

    mk(L"BUTTON", L"Refresh devices", BS_PUSHBUTTON, 10, 44, 130, 26, IDC_REFRESH);
    mk(L"STATIC", L"Device:", SS_RIGHT, 150, 48, 55, 18, 0);
    HWND combo = CreateWindowExW(0, L"COMBOBOX", L"", WS_CHILD | WS_VISIBLE | CBS_DROPDOWNLIST | WS_VSCROLL,
                                 210, 46, 315, 200, g_hwnd, (HMENU)IDC_DEVICES, GetModuleHandleW(nullptr), nullptr);
    if (g_font) SendMessageW(combo, WM_SETFONT, (WPARAM)g_font, TRUE);
    SendMessageW(combo, CB_ADDSTRING, 0, (LPARAM)L"(auto)");
    SendMessageW(combo, CB_SETCURSEL, 0, 0);

    HWND tabs = mk(WC_TABCONTROLW, L"", 0, 10, 80, 515, 285, IDC_TABS);
    TCITEMW it{}; it.mask = TCIF_TEXT;
    it.pszText = (LPWSTR)L"Send SMS";  TabCtrl_InsertItem(tabs, 0, &it);
    it.pszText = (LPWSTR)L"Type text"; TabCtrl_InsertItem(tabs, 1, &it);
    it.pszText = (LPWSTR)L"adb shell"; TabCtrl_InsertItem(tabs, 2, &it);

    const int px = 25, pw = 485, py = 115;  // page content area inside the tab

    // --- SMS page
    g_pageSms.push_back(mk(L"STATIC", L"Phone number", 0, px, py, 200, 18, 0));
    g_pageSms.push_back(mk(L"EDIT", L"", edit, px, py + 20, pw, 24, IDC_SMS_NUM));
    g_pageSms.push_back(mk(L"STATIC", L"Message", 0, px, py + 52, 200, 18, 0));
    g_pageSms.push_back(mk(L"EDIT", L"", medit, px, py + 72, pw, 120, IDC_SMS_MSG));
    g_pageSms.push_back(mk(L"BUTTON", L"Send", BS_DEFPUSHBUTTON, px, py + 200, 120, 32, IDC_SMS_SEND));

    // --- Type page
    g_pageType.push_back(mk(L"STATIC", L"Text to type at the cursor on the phone", 0, px, py, 460, 18, 0));
    g_pageType.push_back(mk(L"EDIT", L"", medit, px, py + 20, pw, 150, IDC_TYPE_TEXT));
    g_pageType.push_back(mk(L"BUTTON", L"Press Enter after", BS_AUTOCHECKBOX, px, py + 178, 200, 22, IDC_TYPE_ENTER));
    g_pageType.push_back(mk(L"BUTTON", L"Send", BS_DEFPUSHBUTTON, px, py + 205, 120, 32, IDC_TYPE_SEND));

    // --- Shell page
    g_pageShell.push_back(mk(L"STATIC", L"adb command (bare text runs as `adb shell <text>`)", 0, px, py, 460, 18, 0));
    g_pageShell.push_back(mk(L"EDIT", L"getprop ro.product.model", edit, px, py + 20, pw - 100, 24, IDC_SH_CMD));
    g_pageShell.push_back(mk(L"BUTTON", L"Run", BS_PUSHBUTTON, px + pw - 90, py + 19, 90, 26, IDC_SH_RUN));
    g_pageShell.push_back(mk(L"EDIT", L"", medit | ES_READONLY, px, py + 52, pw, 160, IDC_SH_OUT));

    mk(L"STATIC", L"Ready.", SS_LEFTNOWORDWRAP | WS_BORDER, 10, 372, 515, 40, IDC_STATUS);

    showPage(0);
}

static void onBrowse() {
    wchar_t file[MAX_PATH] = L"";
    OPENFILENAMEW ofn{};
    ofn.lStructSize = sizeof(ofn);
    ofn.hwndOwner = g_hwnd;
    ofn.lpstrFilter = L"adb.exe\0adb.exe\0All files\0*.*\0";
    ofn.lpstrFile = file;
    ofn.nMaxFile = MAX_PATH;
    ofn.Flags = OFN_FILEMUSTEXIST | OFN_PATHMUSTEXIST;
    if (GetOpenFileNameW(&ofn)) setText(GetDlgItem(g_hwnd, IDC_ADBPATH), file);
}

static void fillDevices(const std::wstring& adbOutput) {
    HWND combo = GetDlgItem(g_hwnd, IDC_DEVICES);
    SendMessageW(combo, CB_RESETCONTENT, 0, 0);
    SendMessageW(combo, CB_ADDSTRING, 0, (LPARAM)L"(auto)");
    int count = 0;
    size_t pos = 0;
    while (pos < adbOutput.size()) {
        size_t nl = adbOutput.find(L'\n', pos);
        std::wstring line = trim(adbOutput.substr(pos, nl == std::wstring::npos ? std::wstring::npos : nl - pos));
        pos = (nl == std::wstring::npos) ? adbOutput.size() : nl + 1;
        if (line.empty() || line.find(L"List of devices") != std::wstring::npos) continue;
        size_t tab = line.find_first_of(L" \t");
        std::wstring serial = (tab == std::wstring::npos) ? line : line.substr(0, tab);
        std::wstring state = (tab == std::wstring::npos) ? L"" : trim(line.substr(tab));
        if (serial.empty()) continue;
        std::wstring label = serial + (state.empty() ? L"" : L"  (" + state + L")");
        SendMessageW(combo, CB_ADDSTRING, 0, (LPARAM)label.c_str());
        count++;
    }
    if (count >= 1) SendMessageW(combo, CB_SETCURSEL, 1, 0);  // first real device
    setText(GetDlgItem(g_hwnd, IDC_STATUS),
            count ? (std::to_wstring(count) + L" device(s) found.") : std::wstring(L"No devices. Connect by USB with USB debugging on."));
}

static LRESULT CALLBACK WndProc(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
    switch (msg) {
        case WM_CREATE:
            g_hwnd = hwnd;
            createUi();
            doRefreshDevices();
            return 0;
        case WM_COMMAND:
            switch (LOWORD(wp)) {
                case IDC_BROWSE:   onBrowse(); return 0;
                case IDC_REFRESH:  doRefreshDevices(); return 0;
                case IDC_SMS_SEND: doSendSms(); return 0;
                case IDC_TYPE_SEND:doType(); return 0;
                case IDC_SH_RUN:   doShell(); return 0;
            }
            return 0;
        case WM_NOTIFY:
            if (((LPNMHDR)lp)->idFrom == IDC_TABS && ((LPNMHDR)lp)->code == TCN_SELCHANGE) {
                showPage(TabCtrl_GetCurSel(GetDlgItem(hwnd, IDC_TABS)));
            }
            return 0;
        case WM_APP_DONE: {
            std::wstring* text = (std::wstring*)lp;
            switch ((Sink)wp) {
                case SINK_STATUS: setText(GetDlgItem(hwnd, IDC_STATUS), *text); setBusy(false); break;
                case SINK_SHELL:  setText(GetDlgItem(hwnd, IDC_SH_OUT), *text);
                                  setText(GetDlgItem(hwnd, IDC_STATUS), L"Done."); setBusy(false); break;
                case SINK_DEVICES:fillDevices(*text); break;
            }
            delete text;
            return 0;
        }
        case WM_DESTROY:
            PostQuitMessage(0);
            return 0;
    }
    return DefWindowProcW(hwnd, msg, wp, lp);
}

int WINAPI wWinMain(HINSTANCE hInst, HINSTANCE, LPWSTR, int nShow) {
    WSADATA wsa;
    WSAStartup(MAKEWORD(2, 2), &wsa);
    INITCOMMONCONTROLSEX icc{ sizeof(icc), ICC_TAB_CLASSES | ICC_STANDARD_CLASSES };
    InitCommonControlsEx(&icc);

    g_font = CreateFontW(-15, 0, 0, 0, FW_NORMAL, 0, 0, 0, DEFAULT_CHARSET,
                         OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, CLEARTYPE_QUALITY,
                         DEFAULT_PITCH | FF_DONTCARE, L"Segoe UI");

    WNDCLASSW wc{};
    wc.lpfnWndProc = WndProc;
    wc.hInstance = hInst;
    wc.hCursor = LoadCursorW(nullptr, IDC_ARROW);
    wc.hbrBackground = (HBRUSH)(COLOR_BTNFACE + 1);
    wc.lpszClassName = L"PcPanelWindow";
    RegisterClassW(&wc);

    // Fixed-size window (no maximize / resize) to keep the layout simple.
    DWORD style = (WS_OVERLAPPEDWINDOW & ~WS_THICKFRAME & ~WS_MAXIMIZEBOX) | WS_VISIBLE;
    RECT r{ 0, 0, 545, 455 };
    AdjustWindowRect(&r, style, FALSE);
    HWND hwnd = CreateWindowExW(0, wc.lpszClassName, L"PcPanel \u2014 Android control panel",
                                style, CW_USEDEFAULT, CW_USEDEFAULT,
                                r.right - r.left, r.bottom - r.top, nullptr, nullptr, hInst, nullptr);
    ShowWindow(hwnd, nShow);

    MSG m;
    while (GetMessageW(&m, nullptr, 0, 0) > 0) {
        if (!IsDialogMessageW(hwnd, &m)) {  // Tab key moves between controls
            TranslateMessage(&m);
            DispatchMessageW(&m);
        }
    }
    WSACleanup();
    return 0;
}
