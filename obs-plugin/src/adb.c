#include "adb.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include <obs-module.h>
#include <util/bmem.h>
#include <util/dstr.h>
#include <util/platform.h>

#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#define ADB_EXE "adb.exe"
#else
#include <sys/wait.h>
#define ADB_EXE "adb"
#endif

static char *adb_path;
static bool searched;

static char *try_path(const char *dir, const char *suffix)
{
	if (!dir || !*dir)
		return NULL;
	struct dstr p = {0};
	dstr_printf(&p, "%s%s", dir, suffix);
	if (os_file_exists(p.array))
		return p.array;
	dstr_free(&p);
	return NULL;
}

static char *search_path_env(void)
{
	const char *path = getenv("PATH");
	if (!path)
		return NULL;
#ifdef _WIN32
	const char sep = ';';
	const char *suffix = "\\" ADB_EXE;
#else
	const char sep = ':';
	const char *suffix = "/" ADB_EXE;
#endif
	char *copy = bstrdup(path);
	char *result = NULL;
	for (char *dir = copy; dir && *dir && !result;) {
		char *next = strchr(dir, sep);
		if (next)
			*next++ = 0;
		result = try_path(dir, suffix);
		dir = next;
	}
	bfree(copy);
	return result;
}

const char *ps_adb_path(void)
{
	if (searched)
		return adb_path;
	searched = true;

	/* 1. adb shipped next to the plugin (data/adb/) */
	char *bundled = obs_module_file("adb/" ADB_EXE);
	if (bundled && os_file_exists(bundled)) {
		adb_path = bundled;
		return adb_path;
	}
	bfree(bundled);

#ifdef _WIN32
	/* 2. Android Studio's SDK, 3. ANDROID_HOME / ANDROID_SDK_ROOT */
	adb_path = try_path(getenv("LOCALAPPDATA"), "\\Android\\Sdk\\platform-tools\\adb.exe");
	if (!adb_path)
		adb_path = try_path(getenv("ANDROID_HOME"), "\\platform-tools\\adb.exe");
	if (!adb_path)
		adb_path = try_path(getenv("ANDROID_SDK_ROOT"), "\\platform-tools\\adb.exe");
#else
	adb_path = try_path(getenv("HOME"), "/Android/Sdk/platform-tools/adb");
	if (!adb_path)
		adb_path = try_path(getenv("ANDROID_HOME"), "/platform-tools/adb");
#endif
	/* 4. PATH */
	if (!adb_path)
		adb_path = search_path_env();

	if (adb_path)
		blog(LOG_INFO, "[phonestream] using adb: %s", adb_path);
	else
		blog(LOG_WARNING, "[phonestream] adb not found; USB mode needs Android platform-tools");
	return adb_path;
}

#ifdef _WIN32
static bool run_hidden(const char *exe, const char *args, DWORD timeout_ms)
{
	struct dstr cmd = {0};
	dstr_printf(&cmd, "\"%s\" %s", exe, args);
	wchar_t *wcmd = NULL;
	os_utf8_to_wcs_ptr(cmd.array, 0, &wcmd);
	dstr_free(&cmd);
	if (!wcmd)
		return false;

	STARTUPINFOW si = {0};
	PROCESS_INFORMATION pi = {0};
	si.cb = sizeof(si);
	BOOL ok = CreateProcessW(NULL, wcmd, NULL, NULL, FALSE, CREATE_NO_WINDOW, NULL, NULL, &si, &pi);
	bfree(wcmd);
	if (!ok)
		return false;

	DWORD exit_code = 1;
	if (WaitForSingleObject(pi.hProcess, timeout_ms) == WAIT_OBJECT_0)
		GetExitCodeProcess(pi.hProcess, &exit_code);
	else
		TerminateProcess(pi.hProcess, 1);
	CloseHandle(pi.hThread);
	CloseHandle(pi.hProcess);
	return exit_code == 0;
}
#else
static bool run_hidden(const char *exe, const char *args, int timeout_ms)
{
	(void)timeout_ms;
	struct dstr cmd = {0};
	dstr_printf(&cmd, "\"%s\" %s >/dev/null 2>&1", exe, args);
	int r = system(cmd.array);
	dstr_free(&cmd);
	return r != -1 && WIFEXITED(r) && WEXITSTATUS(r) == 0;
}
#endif

bool ps_adb_forward(uint16_t port)
{
	const char *adb = ps_adb_path();
	if (!adb)
		return false;
	char args[64];
	snprintf(args, sizeof(args), "forward tcp:%u tcp:%u", (unsigned)port, (unsigned)port);
	/* The first call may start the adb server, which takes a few seconds. */
	return run_hidden(adb, args, 15000);
}

void ps_adb_free(void)
{
	bfree(adb_path);
	adb_path = NULL;
	searched = false;
}
