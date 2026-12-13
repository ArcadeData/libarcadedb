/* SPDX-License-Identifier: Apache-2.0 */
/*
 * The few operating system calls the C smoke test and the C demo need, on POSIX and on Windows: threads, a temporary
 * directory and a watchdog. On POSIX the program defines _DEFAULT_SOURCE and _DARWIN_C_SOURCE before its first include.
 */
#ifndef ARCADEDB_PORTABLE_H
#define ARCADEDB_PORTABLE_H

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#ifdef _WIN32

#include <process.h>
#include <windows.h>

#define AR_LINE_BUFFERED _IONBF /* the Windows runtime rejects _IOLBF without a buffer size */

typedef HANDLE             ar_thread_t;
typedef SRWLOCK            ar_mutex_t;
typedef CONDITION_VARIABLE ar_cond_t;
#define AR_MUTEX_INIT SRWLOCK_INIT
#define AR_COND_INIT CONDITION_VARIABLE_INIT

typedef void *(*ar_thread_fn)(void *);

struct ar_start {
  ar_thread_fn fn;
  void        *arg;
};

static unsigned __stdcall ar_trampoline(void *p) {
  const struct ar_start start = *(struct ar_start *) p;
  free(p);
  start.fn(start.arg);
  return 0;
}

static inline int ar_thread_start(ar_thread_t *thread, ar_thread_fn fn, void *arg) {
  struct ar_start *start = malloc(sizeof *start);
  if (start == NULL)
    return 1;
  start->fn = fn;
  start->arg = arg;
  *thread = (HANDLE) _beginthreadex(NULL, 0, ar_trampoline, start, 0, NULL);
  return *thread == NULL;
}

static inline void ar_thread_join(ar_thread_t thread) {
  WaitForSingleObject(thread, INFINITE);
  CloseHandle(thread);
}

static inline void ar_mutex_lock(ar_mutex_t *m) { AcquireSRWLockExclusive(m); }
static inline void ar_mutex_unlock(ar_mutex_t *m) { ReleaseSRWLockExclusive(m); }
static inline void ar_cond_signal(ar_cond_t *c) { WakeConditionVariable(c); }
static inline void ar_cond_wait(ar_cond_t *c, ar_mutex_t *m) { SleepConditionVariableSRW(c, m, INFINITE, 0); }
static inline void ar_sleep_forever(void) { Sleep(INFINITE); }

/* Paths cross the library boundary as UTF-8; the Windows file functions take UTF-16. */
static inline int ar_wide(const char *utf8, wchar_t *out, int cap) {
  return MultiByteToWideChar(CP_UTF8, 0, utf8, -1, out, cap) == 0;
}

/* Creates a new directory named after prefix below the temporary directory; 0 on success, its UTF-8 path in out. */
static inline int ar_temp_dir(char *out, size_t cap, const char *prefix) {
  wchar_t base[MAX_PATH], dir[MAX_PATH + 64], name[64];
  if (GetTempPathW(MAX_PATH, base) == 0 || ar_wide(prefix, name, 64))
    return 1;
  _snwprintf(dir, MAX_PATH + 64, L"%s%s-%lu-%lu", base, name, GetCurrentProcessId(), GetTickCount());
  if (!CreateDirectoryW(dir, NULL))
    return 1;
  return WideCharToMultiByte(CP_UTF8, 0, dir, -1, out, (int) cap, NULL, NULL) == 0;
}

static inline int ar_is_dir(const char *path) {
  wchar_t wide[1024];
  if (ar_wide(path, wide, 1024))
    return 0;
  const DWORD attributes = GetFileAttributesW(wide);
  return attributes != INVALID_FILE_ATTRIBUTES && (attributes & FILE_ATTRIBUTE_DIRECTORY) != 0;
}

static inline void ar_remove_wide(const wchar_t *dir) {
  wchar_t path[1024];
  WIN32_FIND_DATAW found;
  _snwprintf(path, 1024, L"%s\\*", dir);
  const HANDLE find = FindFirstFileW(path, &found);
  if (find != INVALID_HANDLE_VALUE) {
    do {
      if (wcscmp(found.cFileName, L".") == 0 || wcscmp(found.cFileName, L"..") == 0)
        continue;
      _snwprintf(path, 1024, L"%s\\%s", dir, found.cFileName);
      if (found.dwFileAttributes & FILE_ATTRIBUTE_DIRECTORY)
        ar_remove_wide(path);
      else
        DeleteFileW(path);
    } while (FindNextFileW(find, &found));
    FindClose(find);
  }
  RemoveDirectoryW(dir);
}

/* Removes a directory this program created, with its contents. */
static inline void ar_remove_dir(const char *path) {
  wchar_t wide[1024];
  if (!ar_wide(path, wide, 1024))
    ar_remove_wide(wide);
}

static HANDLE      ar_watchdog_done;
static const char *ar_watchdog_message;
static unsigned    ar_watchdog_seconds;

static unsigned __stdcall ar_watchdog_run(void *unused) {
  (void) unused;
  if (WaitForSingleObject(ar_watchdog_done, ar_watchdog_seconds * 1000) == WAIT_TIMEOUT) {
    printf("%s\n", ar_watchdog_message);
    fflush(stdout);
    TerminateProcess(GetCurrentProcess(), 1); /* not exit(): a hung library may hold the loader lock */
  }
  return 0;
}

/* Ends the process with status 1, after printing message, unless ar_watchdog_cancel() runs within seconds. */
static inline void ar_watchdog(unsigned seconds, const char *message) {
  ar_watchdog_seconds = seconds;
  ar_watchdog_message = message;
  ar_watchdog_done = CreateEventW(NULL, TRUE, FALSE, NULL);
  CloseHandle((HANDLE) _beginthreadex(NULL, 0, ar_watchdog_run, NULL, 0, NULL));
}

static inline void ar_watchdog_cancel(void) { SetEvent(ar_watchdog_done); }

#else

#include <dirent.h>
#include <pthread.h>
#include <signal.h>
#include <sys/stat.h>
#include <unistd.h>

#define AR_LINE_BUFFERED _IOLBF

typedef pthread_t       ar_thread_t;
typedef pthread_mutex_t ar_mutex_t;
typedef pthread_cond_t  ar_cond_t;
#define AR_MUTEX_INIT PTHREAD_MUTEX_INITIALIZER
#define AR_COND_INIT PTHREAD_COND_INITIALIZER

typedef void *(*ar_thread_fn)(void *);

static inline int ar_thread_start(ar_thread_t *thread, ar_thread_fn fn, void *arg) {
  return pthread_create(thread, NULL, fn, arg) != 0;
}
static inline void ar_thread_join(ar_thread_t thread) { pthread_join(thread, NULL); }
static inline void ar_mutex_lock(ar_mutex_t *m) { pthread_mutex_lock(m); }
static inline void ar_mutex_unlock(ar_mutex_t *m) { pthread_mutex_unlock(m); }
static inline void ar_cond_signal(ar_cond_t *c) { pthread_cond_signal(c); }
static inline void ar_cond_wait(ar_cond_t *c, ar_mutex_t *m) { pthread_cond_wait(c, m); }
static inline void ar_sleep_forever(void) {
  for (;;)
    pause();
}

/* Creates a new directory named after prefix below /tmp; 0 on success, its path in out. */
static inline int ar_temp_dir(char *out, size_t cap, const char *prefix) {
  snprintf(out, cap, "/tmp/%s-XXXXXX", prefix);
  return mkdtemp(out) == NULL;
}

static inline int ar_is_dir(const char *path) {
  struct stat st;
  return stat(path, &st) == 0 && S_ISDIR(st.st_mode);
}

/* Removes a directory this program created, with its contents. */
static inline void ar_remove_dir(const char *path) {
  DIR *dir = opendir(path);
  if (dir != NULL) {
    struct dirent *entry;
    while ((entry = readdir(dir)) != NULL) {
      if (strcmp(entry->d_name, ".") == 0 || strcmp(entry->d_name, "..") == 0)
        continue;
      char child[1024];
      snprintf(child, sizeof child, "%s/%s", path, entry->d_name);
      struct stat st;
      if (lstat(child, &st) == 0 && S_ISDIR(st.st_mode))
        ar_remove_dir(child);
      else
        unlink(child);
    }
    closedir(dir);
  }
  rmdir(path);
}

static const char *ar_watchdog_message;

static void ar_watchdog_fired(int sig) {
  (void) sig;
  if (write(1, ar_watchdog_message, strlen(ar_watchdog_message)) < 0 || write(1, "\n", 1) < 0)
    _exit(1);
  _exit(1);
}

/* Ends the process with status 1, after printing message, unless ar_watchdog_cancel() runs within seconds. */
static inline void ar_watchdog(unsigned seconds, const char *message) {
  ar_watchdog_message = message;
  signal(SIGALRM, ar_watchdog_fired);
  alarm(seconds);
}

static inline void ar_watchdog_cancel(void) { alarm(0); }

#endif
#endif
