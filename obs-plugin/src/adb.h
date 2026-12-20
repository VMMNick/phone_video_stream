/* Finds adb.exe and sets up `adb forward` so the phone is reachable on 127.0.0.1 over USB. */
#pragma once

#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>

/* Path of adb, or NULL if it can't be found. The string is owned by the module. */
const char *ps_adb_path(void);

/* Runs `adb forward tcp:port tcp:port`. Returns true if adb reports success. */
bool ps_adb_forward(uint16_t port);

void ps_adb_free(void);
