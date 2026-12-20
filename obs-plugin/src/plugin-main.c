/*
PhoneStream for OBS
Copyright (C) 2026 VMMNick

This program is free software; you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation; either version 2 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License along
with this program. If not, see <https://www.gnu.org/licenses/>
*/

#include <obs-module.h>
#include <plugin-support.h>

#include "adb.h"
#include "decoder.h"
#include "discovery.h"
#include "net.h"

OBS_DECLARE_MODULE()
OBS_MODULE_USE_DEFAULT_LOCALE(PLUGIN_NAME, "en-US")

extern struct obs_source_info phone_source_info;

MODULE_EXPORT const char *obs_module_description(void)
{
	return obs_module_text("Description");
}

bool obs_module_load(void)
{
	if (!ps_net_init()) {
		obs_log(LOG_ERROR, "network init failed");
		return false;
	}
	if (!ps_decoders_startup())
		obs_log(LOG_ERROR, "%s failed to start", ps_decoders_name());
	ps_discovery_start();
	obs_register_source(&phone_source_info);
	obs_log(LOG_INFO, "plugin loaded successfully (version %s)", PLUGIN_VERSION);
	return true;
}

void obs_module_unload(void)
{
	ps_discovery_stop();
	ps_adb_free();
	ps_net_free();
	ps_decoders_shutdown();
	obs_log(LOG_INFO, "plugin unloaded");
}
