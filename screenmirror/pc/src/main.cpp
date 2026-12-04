// mirrorview - shows a rooted phone's screen (from the ScreenMirror app) and controls it.
// Connects to 127.0.0.1:8102, which `adb forward` maps to the phone over USB.
// phone -> PC : [4-byte big-endian length][PNG]  (repeated)
// PC -> phone : one text command per line (t/s/k/x).
// No external libraries: Win32 + Winsock + WIC (windowscodecs, built into Windows) + GDI.

#define WIN32_LEAN_AND_MEAN
#define NOMINMAX  // keep std::min/std::max (windows.h otherwise defines min/max macros)
#include <winsock2.h>
#include <ws2tcpip.h>
#include <windows.h>
#include <windowsx.h>
#include <shlwapi.h>
#include <wincodec.h>

#include <string>
#include <thread>
#include <atomic>
#include <mutex>
#include <vector>
#include <cmath>

#pragma comment(lib, "ws2_32.lib")
#pragma comment(lib, "shlwapi.lib")
#pragma comment(lib, "windowscodecs.lib")
#pragma comment(lib, "ole32.lib")

static const int MIRROR_PORT = 8102;
static const int TOOLBAR_H = 44;

enum { IDC_ADBPATH = 1001, IDC_CONNECT, IDC_BACK, IDC_HOME, IDC_RECENTS };
#define WM_APP_FRAME (WM_APP + 1)
#define WM_APP_STATE (WM_APP + 2)  // wParam: 1 connected / 0 not; lParam: new std::wstring* status

// Android key codes.
static const int KEY_HOME = 3, KEY_BACK = 4, KEY_RECENTS = 187;

static HWND g_hwnd = nullptr;
static HFONT g_font = nullptr;
static std::atomic<bool> g_running{ false };
static std::atomic<SOCKET> g_sock{ INVALID_SOCKET };

static std::mutex g_frameMx;
static int g_fw = 0, g_fh = 0;
static std::vector<uint8_t> g_bgra;  // top-down BGRA, g_fw*g_fh*4

// Left-button drag tracking (screen pixels + device coords of the press).
static bool g_down = false;
static int g_downSX = 0, g_downSY = 0, g_downDX = 0, g_downDY = 0;
static DWORD g_downTick = 0;

// ---------------------------------------------------------------- helpers

static std::wstring getText(HWND h) {
    int n = GetWindowTextLengthW(h);
    std::wstring w(n, L'\0');
    if (n) GetWindowTextW(h, &w[0], n + 1);
    return w;
}

static std::wstring adbExe() {
    std::wstring p = getText(GetDlgItem(g_hwnd, IDC_ADBPATH));
    return p.empty() ? L"adb" : p;
}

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

static void sendLine(const std::string& s) {
    SOCKET sock = g_sock.load();
    if (sock == INVALID_SOCKET) return;
    std::string line = s + "\n";
    send(sock, line.data(), (int)line.size(), 0);
}

static bool recvAll(SOCKET s, char* buf, int n) {
    int got = 0;
    while (got < n) {
        int r = recv(s, buf + got, n - got, 0);
        if (r <= 0) return false;
        got += r;
    }
    return true;
}

// ---------------------------------------------------------------- PNG decode (WIC)

static IWICImagingFactory* g_wic = nullptr;

static bool decodePng(const uint8_t* data, UINT size, int& outW, int& outH, std::vector<uint8_t>& outBgra) {
    if (!g_wic) return false;
    IWICStream* stream = nullptr;
    IWICBitmapDecoder* decoder = nullptr;
    IWICBitmapFrameDecode* frame = nullptr;
    IWICBitmapSource* converted = nullptr;
    bool ok = false;
    do {
        if (FAILED(g_wic->CreateStream(&stream))) break;
        if (FAILED(stream->InitializeFromMemory(const_cast<BYTE*>(data), size))) break;
        if (FAILED(g_wic->CreateDecoderFromStream(stream, nullptr, WICDecodeMetadataCacheOnDemand, &decoder))) break;
        if (FAILED(decoder->GetFrame(0, &frame))) break;
        if (FAILED(WICConvertBitmapSource(GUID_WICPixelFormat32bppBGRA, frame, &converted))) break;
        UINT w = 0, h = 0;
        if (FAILED(converted->GetSize(&w, &h)) || w == 0 || h == 0) break;
        outW = (int)w; outH = (int)h;
        outBgra.resize((size_t)w * h * 4);
        if (FAILED(converted->CopyPixels(nullptr, w * 4, (UINT)outBgra.size(), outBgra.data()))) break;
        ok = true;
    } while (false);
    if (converted) converted->Release();
    if (frame) frame->Release();
    if (decoder) decoder->Release();
    if (stream) stream->Release();
    return ok;
}

// ---------------------------------------------------------------- worker

static void worker(std::wstring adbPath) {
    CoInitializeEx(nullptr, COINIT_MULTITHREADED);
    CoCreateInstance(CLSID_WICImagingFactory, nullptr, CLSCTX_INPROC_SERVER, IID_PPV_ARGS(&g_wic));

    std::wstring fwd = L"\"" + adbPath + L"\" forward tcp:" + std::to_wstring(MIRROR_PORT) +
        L" tcp:" + std::to_wstring(MIRROR_PORT);
    runProcess(fwd);

    SOCKET s = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
    if (s == INVALID_SOCKET) { postState(0, L"socket() failed"); g_running = false; return; }
    sockaddr_in addr{};
    addr.sin_family = AF_INET;
    addr.sin_port = htons((u_short)MIRROR_PORT);
    InetPtonW(AF_INET, L"127.0.0.1", &addr.sin_addr);
    if (connect(s, (sockaddr*)&addr, sizeof(addr)) != 0) {
        closesocket(s);
        postState(0, L"Could not connect. Is the phone connected and mirroring started?");
        g_running = false;
        return;
    }
    g_sock = s;
    postState(1, L"Connected.");

    std::vector<uint8_t> png;
    while (g_running) {
        unsigned char hdr[4];
        if (!recvAll(s, (char*)hdr, 4)) break;
        int len = (hdr[0] << 24) | (hdr[1] << 16) | (hdr[2] << 8) | hdr[3];
        if (len <= 0 || len > 64 * 1024 * 1024) break;
        png.resize(len);
        if (!recvAll(s, (char*)png.data(), len)) break;
        int w = 0, h = 0;
        std::vector<uint8_t> bgra;
        if (decodePng(png.data(), (UINT)len, w, h, bgra)) {
            {
                std::lock_guard<std::mutex> lk(g_frameMx);
                g_fw = w; g_fh = h; g_bgra.swap(bgra);
            }
            PostMessageW(g_hwnd, WM_APP_FRAME, 0, 0);
        }
    }

    g_sock = INVALID_SOCKET;
    closesocket(s);
    bool wanted = g_running;
    g_running = false;
    if (g_wic) { g_wic->Release(); g_wic = nullptr; }
    CoUninitialize();
    postState(0, wanted ? L"Disconnected (connection closed)." : L"Disconnected.");
}

// ---------------------------------------------------------------- geometry + input

// Letterboxed fit of the frame inside the view area (below the toolbar).
static void computeFit(double& scale, int& ox, int& oy, int& dw, int& dh, int& fw, int& fh) {
    RECT rc; GetClientRect(g_hwnd, &rc);
    int availW = rc.right, availH = rc.bottom - TOOLBAR_H;
    std::lock_guard<std::mutex> lk(g_frameMx);
    fw = g_fw; fh = g_fh;
    if (fw <= 0 || fh <= 0 || availW <= 0 || availH <= 0) { scale = 0; ox = oy = dw = dh = 0; return; }
    scale = std::min((double)availW / fw, (double)availH / fh);
    dw = (int)(fw * scale); dh = (int)(fh * scale);
    ox = (availW - dw) / 2;
    oy = TOOLBAR_H + (availH - dh) / 2;
}

// Map a client-area point to device pixels. Returns false if outside the image.
static bool toDevice(int px, int py, int& dx, int& dy) {
    double scale; int ox, oy, dw, dh, fw, fh;
    computeFit(scale, ox, oy, dw, dh, fw, fh);
    if (scale <= 0) return false;
    if (px < ox || px >= ox + dw || py < oy || py >= oy + dh) return false;
    dx = (int)((px - ox) / scale);
    dy = (int)((py - oy) / scale);
    if (dx < 0) dx = 0; if (dx >= fw) dx = fw - 1;
    if (dy < 0) dy = 0; if (dy >= fh) dy = fh - 1;
    return true;
}

static void onPaint() {
    PAINTSTRUCT ps;
    HDC hdc = BeginPaint(g_hwnd, &ps);
    RECT rc; GetClientRect(g_hwnd, &rc);

    // View background (below the toolbar).
    RECT view{ 0, TOOLBAR_H, rc.right, rc.bottom };
    HBRUSH bg = (HBRUSH)GetStockObject(BLACK_BRUSH);
    FillRect(hdc, &view, bg);

    double scale; int ox, oy, dw, dh, fw, fh;
    computeFit(scale, ox, oy, dw, dh, fw, fh);
    if (scale > 0) {
        std::lock_guard<std::mutex> lk(g_frameMx);
        if (!g_bgra.empty() && g_fw == fw && g_fh == fh) {
            BITMAPINFO bi{};
            bi.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
            bi.bmiHeader.biWidth = fw;
            bi.bmiHeader.biHeight = -fh;  // top-down
            bi.bmiHeader.biPlanes = 1;
            bi.bmiHeader.biBitCount = 32;
            bi.bmiHeader.biCompression = BI_RGB;
            SetStretchBltMode(hdc, HALFTONE);
            SetBrushOrgEx(hdc, 0, 0, nullptr);
            StretchDIBits(hdc, ox, oy, dw, dh, 0, 0, fw, fh, g_bgra.data(), &bi, DIB_RGB_COLORS, SRCCOPY);
        }
    }
    EndPaint(g_hwnd, &ps);
}

static void startStop() {
    if (!g_running) {
        g_running = true;
        SetWindowTextW(GetDlgItem(g_hwnd, IDC_CONNECT), L"Disconnect");
        SetWindowTextW(g_hwnd, L"mirrorview \u2014 connecting\u2026");
        std::thread(worker, adbExe()).detach();
    } else {
        g_running = false;
        SOCKET s = g_sock.exchange(INVALID_SOCKET);
        if (s != INVALID_SOCKET) closesocket(s);
    }
}

// ---------------------------------------------------------------- UI

static void createUi() {
    const DWORD edit = WS_CHILD | WS_VISIBLE | WS_BORDER | ES_AUTOHSCROLL;
    const DWORD btn = WS_CHILD | WS_VISIBLE | BS_PUSHBUTTON;
    HINSTANCE hi = GetModuleHandleW(nullptr);

    std::wstring def = L"D:\\AndroidTools\\Sdk\\platform-tools\\adb.exe";
    if (!PathFileExistsW(def.c_str())) def = L"adb";
    CreateWindowExW(0, L"EDIT", def.c_str(), edit, 8, 10, 300, 24, g_hwnd, (HMENU)IDC_ADBPATH, hi, nullptr);
    CreateWindowExW(0, L"BUTTON", L"Connect", btn | BS_DEFPUSHBUTTON, 314, 8, 90, 28, g_hwnd, (HMENU)IDC_CONNECT, hi, nullptr);
    CreateWindowExW(0, L"BUTTON", L"Back", btn, 412, 8, 64, 28, g_hwnd, (HMENU)IDC_BACK, hi, nullptr);
    CreateWindowExW(0, L"BUTTON", L"Home", btn, 480, 8, 64, 28, g_hwnd, (HMENU)IDC_HOME, hi, nullptr);
    CreateWindowExW(0, L"BUTTON", L"Recents", btn, 548, 8, 74, 28, g_hwnd, (HMENU)IDC_RECENTS, hi, nullptr);

    for (int id : { IDC_ADBPATH, IDC_CONNECT, IDC_BACK, IDC_HOME, IDC_RECENTS }) {
        if (g_font) SendMessageW(GetDlgItem(g_hwnd, id), WM_SETFONT, (WPARAM)g_font, TRUE);
    }
}

static LRESULT CALLBACK WndProc(HWND hwnd, UINT msg, WPARAM wp, LPARAM lp) {
    switch (msg) {
        case WM_CREATE:
            g_hwnd = hwnd;
            createUi();
            return 0;
        case WM_COMMAND:
            switch (LOWORD(wp)) {
                case IDC_CONNECT: startStop(); SetFocus(hwnd); break;
                case IDC_BACK: sendLine("k " + std::to_string(KEY_BACK)); SetFocus(hwnd); break;
                case IDC_HOME: sendLine("k " + std::to_string(KEY_HOME)); SetFocus(hwnd); break;
                case IDC_RECENTS: sendLine("k " + std::to_string(KEY_RECENTS)); SetFocus(hwnd); break;
            }
            return 0;
        case WM_APP_FRAME: {
            RECT view; GetClientRect(hwnd, &view); view.top = TOOLBAR_H;
            InvalidateRect(hwnd, &view, FALSE);
            return 0;
        }
        case WM_APP_STATE: {
            std::wstring* s = (std::wstring*)lp;
            SetWindowTextW(hwnd, (L"mirrorview \u2014 " + *s).c_str());
            SetWindowTextW(GetDlgItem(hwnd, IDC_CONNECT), wp ? L"Disconnect" : L"Connect");
            delete s;
            return 0;
        }
        case WM_ERASEBKGND:
            return 1;  // the toolbar strip is covered by controls; the view is painted in WM_PAINT
        case WM_PAINT:
            onPaint();
            return 0;
        case WM_LBUTTONDOWN: {
            SetFocus(hwnd);
            int x = GET_X_LPARAM(lp), y = GET_Y_LPARAM(lp);
            int dx, dy;
            if (toDevice(x, y, dx, dy)) {
                g_down = true; g_downSX = x; g_downSY = y; g_downDX = dx; g_downDY = dy; g_downTick = GetTickCount();
                SetCapture(hwnd);
            }
            return 0;
        }
        case WM_LBUTTONUP: {
            if (g_down) {
                g_down = false;
                ReleaseCapture();
                int x = GET_X_LPARAM(lp), y = GET_Y_LPARAM(lp);
                int dx, dy;
                bool inside = toDevice(x, y, dx, dy);
                if (!inside) { dx = g_downDX; dy = g_downDY; }
                int moved = abs(x - g_downSX) + abs(y - g_downSY);
                if (moved < 8) {
                    sendLine("t " + std::to_string(g_downDX) + " " + std::to_string(g_downDY));
                } else {
                    int ms = (int)(GetTickCount() - g_downTick);
                    if (ms < 50) ms = 50; if (ms > 3000) ms = 3000;
                    sendLine("s " + std::to_string(g_downDX) + " " + std::to_string(g_downDY) + " " +
                             std::to_string(dx) + " " + std::to_string(dy) + " " + std::to_string(ms));
                }
            }
            return 0;
        }
        case WM_MOUSEWHEEL: {
            POINT pt{ GET_X_LPARAM(lp), GET_Y_LPARAM(lp) };
            ScreenToClient(hwnd, &pt);
            int dx, dy;
            if (toDevice(pt.x, pt.y, dx, dy)) {
                int delta = GET_WHEEL_DELTA_WPARAM(wp);
                int y2 = dy + (delta > 0 ? -300 : 300);
                sendLine("s " + std::to_string(dx) + " " + std::to_string(dy) + " " +
                         std::to_string(dx) + " " + std::to_string(y2) + " 120");
            }
            return 0;
        }
        case WM_KEYDOWN:
            switch (wp) {
                case VK_BACK: sendLine("k 67"); return 0;    // DEL
                case VK_RETURN: sendLine("k 66"); return 0;  // ENTER
                case VK_ESCAPE: sendLine("k " + std::to_string(KEY_BACK)); return 0;
                case VK_TAB: sendLine("k 61"); return 0;     // TAB
            }
            return 0;
        case WM_CHAR: {
            if (wp >= 32 && wp != 127) {
                wchar_t wc = (wchar_t)wp;
                char utf8[8]{};
                int n = WideCharToMultiByte(CP_UTF8, 0, &wc, 1, utf8, sizeof(utf8), nullptr, nullptr);
                if (n > 0) sendLine("x " + std::string(utf8, n));
            }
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

    g_font = CreateFontW(-15, 0, 0, 0, FW_NORMAL, 0, 0, 0, DEFAULT_CHARSET,
                         OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, CLEARTYPE_QUALITY,
                         DEFAULT_PITCH | FF_DONTCARE, L"Segoe UI");

    WNDCLASSW wc{};
    wc.lpfnWndProc = WndProc;
    wc.hInstance = hInst;
    wc.hCursor = LoadCursorW(nullptr, IDC_ARROW);
    wc.hbrBackground = (HBRUSH)(COLOR_BTNFACE + 1);
    wc.lpszClassName = L"MirrorViewWindow";
    RegisterClassW(&wc);

    HWND hwnd = CreateWindowExW(0, wc.lpszClassName, L"mirrorview \u2014 phone screen",
                                WS_OVERLAPPEDWINDOW | WS_VISIBLE, CW_USEDEFAULT, CW_USEDEFAULT, 520, 900,
                                nullptr, nullptr, hInst, nullptr);
    ShowWindow(hwnd, nShow);

    MSG m;
    while (GetMessageW(&m, nullptr, 0, 0) > 0) {
        TranslateMessage(&m);
        DispatchMessageW(&m);
    }
    WSACleanup();
    return 0;
}
