# Spowotify - an open music player framework.
# Copyright (C) 2026 Spowotify contributors. Portions are derived from the
# upstream projects listed in NOTICE.md, whose authors retain their copyright.
#
# This file is part of Spowotify and is distributed under the terms of the
# GNU Affero General Public License version 3. See LICENSE and NOTICE.md in
# the project root. Spowotify is not affiliated with, endorsed by, or
# sponsored by any music streaming service.

# The plugin host is called directly by the app; nothing reaches its classes by name. The slot
# services are kept through the manifest, and the plugin API contracts that extensions link
# against are kept by the app's rules (com.music.spotui.plugin.api.**). Classes and members the
# app does not use are removed by R8.

# Approved Dangerous Mode plugins may implement this interface to provide a playback provider. No
# class in the host implements it, so R8 would otherwise remove it.
-keep interface com.music.spotui.plugin.host.dangerous.DangerousProviderDeclaration { *; }
