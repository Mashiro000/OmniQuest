#define UNICODE
#define _UNICODE
#define WIN32_LEAN_AND_MEAN

#include <windows.h>
#include <wchar.h>

#define BUF_LEN 4096

int WINAPI wWinMain(HINSTANCE hInstance, HINSTANCE hPrevInstance, PWSTR lpCmdLine, int nCmdShow) {
    (void)hInstance;
    (void)hPrevInstance;
    (void)nCmdShow;

    wchar_t modulePath[BUF_LEN];
    DWORD len = GetModuleFileNameW(NULL, modulePath, BUF_LEN);
    if (len == 0 || len >= BUF_LEN) {
        MessageBoxW(NULL, L"无法定位程序所在目录。", L"OmniQuest 小帮手", MB_OK | MB_ICONERROR);
        return 1;
    }

    wchar_t *lastSlash = wcsrchr(modulePath, L'\\');
    if (!lastSlash) {
        MessageBoxW(NULL, L"无法解析程序路径。", L"OmniQuest 小帮手", MB_OK | MB_ICONERROR);
        return 1;
    }
    *lastSlash = L'\0';

    wchar_t workDir[BUF_LEN];
    wchar_t targetExe[BUF_LEN];
    _snwprintf_s(workDir, BUF_LEN, _TRUNCATE, L"%s\\data", modulePath);
    _snwprintf_s(targetExe, BUF_LEN, _TRUNCATE, L"%s\\data\\OmniQuestCompanion.exe", modulePath);

    if (GetFileAttributesW(targetExe) == INVALID_FILE_ATTRIBUTES) {
        MessageBoxW(
            NULL,
            L"未找到程序运行文件（data\\OmniQuestCompanion.exe）。\n\n请先将压缩包完整解压，并保持「OmniQuest 小帮手.exe」与「data」文件夹在同一目录下。",
            L"OmniQuest 小帮手",
            MB_OK | MB_ICONERROR
        );
        return 1;
    }

    wchar_t cmdLine[BUF_LEN * 2];
    if (lpCmdLine && lpCmdLine[0] != L'\0') {
        _snwprintf_s(cmdLine, BUF_LEN * 2, _TRUNCATE, L"\"%s\" %s", targetExe, lpCmdLine);
    } else {
        _snwprintf_s(cmdLine, BUF_LEN * 2, _TRUNCATE, L"\"%s\"", targetExe);
    }

    STARTUPINFOW si;
    PROCESS_INFORMATION pi;
    ZeroMemory(&si, sizeof(si));
    ZeroMemory(&pi, sizeof(pi));
    si.cb = sizeof(si);

    if (!CreateProcessW(targetExe, cmdLine, NULL, NULL, FALSE, 0, NULL, workDir, &si, &pi)) {
        MessageBoxW(
            NULL,
            L"启动 OmniQuest 小帮手失败，请确认 Windows 10/11 系统组件正常或重新解压。",
            L"OmniQuest 小帮手",
            MB_OK | MB_ICONERROR
        );
        return 1;
    }

    CloseHandle(pi.hThread);
    CloseHandle(pi.hProcess);
    return 0;
}
