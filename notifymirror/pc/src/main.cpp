// NotifyView - shows phone notifications (from the NotifyMirror app) in a Win32 ListView.
// Connects to 127.0.0.1:8101, which `adb forward` maps to the phone over USB.
// No external libraries: Win32 + common controls + Winsock only.

#define WIN32_LEAN_AND_MEAN
#include <winsock2.h>
#include <ws2tcpip.h>
#include <windows.h>
#include <commctrl.h>
#include <shlwapi.h>

#include <string>
#include <thread>
#include <atomic>
#include <cstdlib>

#pragma comment(lib, "ws2_32.lib")
#pragma comment(lib, "comctl32.lib")
#pragma comment(lib, "shlwapi.lib")
#pragma comment(linker, "/manifestdependency:\"type='win32' name='Microsoft.Windows.Common-Controls' version='6.0.0.0' processorArchitecture='*' publicKeyToken='6595b64144ccf1df' language='*'\"")

static const int NOTIF_PORT = 8101;

enum { IDC_ADBPATH = 1001, IDC_CONNECT, IDC_CLEAR, IDC_LIST, IDC_STATUS };
#define WM_APP_NOTIF (WM_APP + 1)
#define WM_APP_STATE (WM_APP + 2)  // wParam: 1 connected, 0 disconnected; lParam: new wstring* status

struct Notif { std::wstring time, app, title, text; };

static HWND g_hwnd = nullptr, g_list = nullptr;
static HFONT g_font = nullptr;
static std::atomic<bool> g_running{ false };
static std::atomic<SOCKET> g_sock{ INVALID_SOCKET };

// ---------------------------------------------------------------- helpers

static std::wstring widen(const std::string& s, UINT cp = CP_UTF8) {
    if (s.empty()) return L"";
    int n = MultiByteToWideChar(cp, 0, s.data(), (int)s.size(), nullptr, 0);
    std::wstring w(n, L'\0');
    MultiByteToWideChar(cp, 0, s.data(), (int)s.size(), &w[0], n);
    return w;
}

static std::wstring getText(HWND h) {
    int n = GetWindowTextLengthW(h);
    std::wstring w(n, L'\0');
    if (n) GetWindowTextW(h, &w[0], n + 1);
    return w;
}

// Extract a value (quoted string or bare number) for "key" from a flat JSON object.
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
            if (json[i] == '\\' && i + 1 < json.size()) {
                i++;
                switch (json[i]) { case 'n': v += ' '; break; case 't': v += ' '; break; default: v += json[i]; }
            } else v += json[i];
            i++;
        }
        return v;
    }
    size_t end = json.find_first_of(",}", i);
    return json.substr(i, end == std::string::npos ? std::string::npos : end - i);
}

static std::wstring formatTime(long long ms) {
    ULONGLONG ft100 = (ULONGLONG)ms * 10000ULL + 116444736000000000ULL;  // Unix ms -> FILETIME
    FILETIME ft{ (DWORD)(ft100 & 0xFFFFFFFF), (DWORD)(ft100 >> 32) }, local;
    SYSTEMTIME st;
    if (FileTimeToLocalFileTime(&ft, &local) && FileTimeToSystemTime(&local, &st)) {
        wchar_t b[32];
        wsprintfW(b, L"%02d:%02d:%02d", st.wHour, st.wMinute, st.wSecond);
        return b;
    }
    return L"";
}

static std::wstring adbExe() {
    std::wstring p = getText(GetDlgItem(g_hwnd, IDC_ADBPATH));
    return p.empty() ? L"adb" : p;
}

// Runs a command, waits up to timeoutMs, ignores output.
static void runProcess(const std::wstring& cmd, DWORD timeoutMs = 10000) {
    STARTUPINFOW si{}; si.cb = sizeof(si); si.dwFlags = STARTF_USESHOWWINDOW; si.wShowWindow = SW_HIDE;
    PROCESS_INFORMATION pi{};
    std::wstring mut = cmd;
    if (CreateProcessW(nullptr, &mut[0], nullptr, nullptr, FALSE, CREATE_NO_WINDOW, nullptr, nullptr, &si, &pi)) {
        WaitForSingleObject(pi.hProcess, timeoutMs);
        CloseHandle(pi.hThread);
        CloseHandle(pi.hProcess);
    }
}

static void postState(int connected, const std::wstring& status) {
    PostMessageW(g_hwnd, WM_APP_STATE, (WPARAM)connected, (LPARAM)new std::wstring(status));
}

// ---------------------------------------------------------------- worker

static void worker(std::wstring adbPath) {
    std::wstring fwd;
    fwd = L"\"" + adbPath + L"\" forward tcp:" + std::to_wstring(NOTIF_PORT) + L" tcp:" + std::to_wstring(NOTIF_PORT);
    runProcess(fwd);

    SOCKET s = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
    if (s == INVALID_SOCKET) { postState(0, L"socket() failed"); g_running = false; return; }
    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_port = htons((u_short)NOTIF_PORT);
    InetPtonW(AF_INET, L"127.0.0.1", &addr.sin_addr);
    if (connect(s, (sockaddr*)&addr, sizeof(addr)) != 0) {
        closesocket(s);
        postState(0, L"Could not connect. Is the phone connected and Notification access on?");
        g_running = false;
        return;
    }
    g_sock = s;
    postState(1, L"Connected. Waiting for notifications\u2026");

    std::string buf;
    char tmp[2048];
    while (g_running) {
        int n = recv(s, tmp, sizeof(tmp), 0);
        if (n <= 0) break;
        buf.append(tmp, n);
        size_t nl;
        while ((nl = buf.find('\n')) != std::string::npos) {
            std::string line = buf.substr(0, nl);
            buf.erase(0, nl + 1);
            if (line.empty()) continue;
            Notif* item = new Notif{
                formatTime(_atoi64(jsonField(line, "time").c_str())),
                widen(jsonField(line, "app")),
                widen(jsonField(line, "title")),
                widen(jsonField(line, "text")),
            };
            PostMessageW(g_hwnd, WM_APP_NOTIF, 0, (LPARAM)item);
        }
    }
    g_sock = INVALID_SOCKET;
    closesocket(s);
    bool wanted = g_running;
    g_running = false;
    postState(0, wanted ? L"Disconnected (connection closed)." : L"Disconnected.");
}

// ---------------------------------------------------------------- UI

static void addColumn(int i, const wchar_t* title, int width) {
    LVCOLUMNW c{};
    c.mask = LVCF_TEXT | LVCF_WIDTH;
    c.pszText = (LPWSTR)title;
    c.cx = width;
    ListView_InsertColumn(g_list, i, &c);
}

static void addNotif(Notif* n) {
    int row = ListView_GetItemCount(g_list);
    LVITEMW it{};
    it.mask = LVIF_TEXT;
    it.iItem = row;
    it.pszText = (LPWSTR)n->time.c_str();
    ListView_InsertItem(g_list, &it);
    ListView_SetItemText(g_list, row, 1, (LPWSTR)n->app.c_str());
    ListView_SetItemText(g_list, row, 2, (LPWSTR)n->title.c_str());
    ListView_SetItemText(g_list, row, 3, (LPWSTR)n->text.c_str());
    ListView_EnsureVisible(g_list, row, FALSE);
}

static void startStop() {
    if (!g_running) {
        g_running = true;
        SetWindowTextW(GetDlgItem(g_hwnd, IDC_CONNECT), L"Disconnect");
        SetWindowTextW(GetDlgItem(g_hwnd, IDC_STATUS), L"Connecting\u2026");
        std::wstring adb = adbExe();
        std::thread(worker, adb).detach();
    } else {
        g_running = false;
        SOCKET s = g_sock.exchange(INVALID_SOCKET);
        if (s != INVALID_SOCKET) closesocket(s);  // break recv
    }
}

static void layout() {
    RECT rc; GetClientRect(g_hwnd, &rc);
    MoveWindow(g_list, 10, 78, rc.right - 20, rc.bottom - 78 - 34, TRUE);
    MoveWindow(GetDlgItem(g_hwnd, IDC_STATUS), 10, rc.bottom - 28, rc.right - 20, 22, TRUE);
}

static void createUi() {
    const DWORD edit = WS_CHILD | WS_VISIBLE | WS_BORDER | ES_AUTOHSCROLL;
    const DWORD btn = WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON;
    HINSTANCE hi = GetModuleHandleW(nullptr);

    CreateWindowExW(0, L"STATIC", L"adb path:", WS_CHILD | WS_VISIBLE | SS_RIGHT, 10, 14, 60, 18, g_hwnd, nullptr, hi, nullptr);
    std::wstring def = L"D:\\AndroidTools\\Sdk\\platform-tools\\adb.exe";
    if (!PathFileExistsW(def.c_str())) def = L"adb";
    CreateWindowExW(0, L"EDIT", def.c_str(), edit, 75, 11, 360, 24, g_hwnd, (HMENU)IDC_ADBPATH, hi, nullptr);
    CreateWindowExW(0, L"BUTTON", L"Connect", btn | BS_DEFPUSHBUTTON, 10, 42, 110, 28, g_hwnd, (HMENU)IDC_CONNECT, hi, nullptr);
    CreateWindowExW(0, L"BUTTON", L"Clear", btn, 130, 42, 90, 28, g_hwnd, (HMENU)IDC_CLEAR, hi, nullptr);

    g_list = CreateWindowExW(0, WC_LISTVIEWW, L"", WS_CHILD | WS_VISIBLE | WS_BORDER | LVS_REPORT | LVS_SHOWSELALWAYS,
                             10, 78, 760, 360, g_hwnd, (HMENU)IDC_LIST, hi, nullptr);
    ListView_SetExtendedListViewStyle(g_list, LVS_EX_FULLROWSELECT | LVS_EX_GRIDLINES);
    addColumn(0, L"Time", 80);
    addColumn(1, L"App", 150);
    addColumn(2, L"Title", 200);
    addColumn(3, L"Text", 320);

    CreateWindowExW(0, L"STATIC", L"Not connected.", WS_CHILD | WS_VISIBLE | SS_LEFTNOWORDWRAP,
                    10, 446, 760, 22, g_hwnd, (HMENU)IDC_STATUS, hi, nullptr);

    // One font for every control.
    for (HWND h : { GetDlgItem(g_hwnd, IDC_ADBPATH), GetDlgItem(g_hwnd, IDC_CONNECT),
                    GetDlgItem(g_hwnd, IDC_CLEAR), g_list, GetDlgItem(g_hwnd, IDC_STATUS) }) {
        if (g_font) SendMessageW(h, WM_SETFONT, (WPARAM)g_font, TRUE);
    }
}

static LRESULT CALLBACK WndProc(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
    switch (msg) {
        case WM_CREATE:
            g_hwnd = hwnd;
            createUi();
            return 0;
        case WM_SIZE:
            if (g_list) layout();
            return 0;
        case WM_COMMAND:
            if (LOWORD(wp) == IDC_CONNECT) startStop();
            else if (LOWORD(wp) == IDC_CLEAR) ListView_DeleteAllItems(g_list);
            return 0;
        case WM_APP_NOTIF: {
            Notif* n = (Notif*)lp;
            addNotif(n);
            delete n;
            return 0;
        }
        case WM_APP_STATE: {
            std::wstring* s = (std::wstring*)lp;
            SetWindowTextW(GetDlgItem(hwnd, IDC_STATUS), s->c_str());
            SetWindowTextW(GetDlgItem(hwnd, IDC_CONNECT), wp ? L"Disconnect" : L"Connect");
            delete s;
            return 0;
        }
        case WM_DESTROY:
            g_running = false;
            { SOCKET s = g_sock.exchange(INVALID_SOCKET); if (s != INVALID_SOCKET) closesocket(s); }
            PostQuitMessage(0);
            return 0;
    }
    return DefWindowProcW(hwnd, msg, wp, lp);
}

int WINAPI wWinMain(HINSTANCE hInst, HINSTANCE, LPWSTR, int nShow) {
    WSADATA wsa;
    WSAStartup(MAKEWORD(2, 2), &wsa);
    INITCOMMONCONTROLSEX icc{ sizeof(icc), ICC_LISTVIEW_CLASSES | ICC_STANDARD_CLASSES };
    InitCommonControlsEx(&icc);

    g_font = CreateFontW(-15, 0, 0, 0, FW_NORMAL, 0, 0, 0, DEFAULT_CHARSET,
                         OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, CLEARTYPE_QUALITY,
                         DEFAULT_PITCH | FF_DONTCARE, L"Segoe UI");

    WNDCLASSW wc{};
    wc.lpfnWndProc = WndProc;
    wc.hInstance = hInst;
    wc.hCursor = LoadCursorW(nullptr, IDC_ARROW);
    wc.hbrBackground = (HBRUSH)(COLOR_BTNFACE + 1);
    wc.lpszClassName = L"NotifyViewWindow";
    RegisterClassW(&wc);

    HWND hwnd = CreateWindowExW(0, wc.lpszClassName, L"NotifyView \u2014 phone notifications",
                                WS_OVERLAPPEDWINDOW | WS_VISIBLE, CW_USEDEFAULT, CW_USEDEFAULT, 800, 520,
                                nullptr, nullptr, hInst, nullptr);
    ShowWindow(hwnd, nShow);

    MSG m;
    while (GetMessageW(&m, nullptr, 0, 0) > 0) {
        if (!IsDialogMessageW(hwnd, &m)) {
            TranslateMessage(&m);
            DispatchMessageW(&m);
        }
    }
    WSACleanup();
    return 0;
}
