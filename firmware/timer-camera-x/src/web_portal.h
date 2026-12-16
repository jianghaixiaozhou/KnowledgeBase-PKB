#pragma once

#include <Arduino.h>
#include "config_store.h"

class WebPortal {
   public:
    // Start AP "ArkMind-Cam-Setup" (192.168.4.1) and serve configuration + live test capture UI
    // until user clicks Save/Reboot or timeoutMs elapses.
    static void runBlocking(CamConfig& cfg, uint32_t timeoutMs = 5UL * 60UL * 1000UL);
};
