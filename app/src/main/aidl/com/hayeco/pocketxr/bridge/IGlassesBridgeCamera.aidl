/*
 * Copyright 2026 Mike Haye
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */
package com.hayeco.pocketxr.bridge;

/** Link version 3: what the bridge says about the side camera. The pictures themselves are only ever in shared memory. */
oneway interface IGlassesBridgeCamera {
    /** A new picture is in [slot]. A slow reader may get several of these at once: only the last matters. */
    void frame(int slot, long sequence);

    /** No more pictures will come: why, word for word. */
    void ended(String why);
}
