#pragma once

#include <cmath>
#include <cstdint>

class DoubleTap {
  public:
    static constexpr uint64_t TapMs = 200;
    static constexpr uint64_t GapMs = 250;

    // A finger lifted in place; returns true for the second tap of a pair
    bool tap(float x, float y, uint64_t pressedAt, uint64_t now, float maxDistance) {
      if(now-pressedAt>TapMs) {
        reset();
        return false;
        }
      const bool second = armed && pressedAt-releasedAt<=GapMs && std::hypot(x-lastX,y-lastY)<=maxDistance;
      armed      = !second;
      releasedAt = now;
      lastX      = x;
      lastY      = y;
      return second;
      }

    void reset() { armed=false; }

  private:
    uint64_t releasedAt = 0;
    float    lastX      = 0;
    float    lastY      = 0;
    bool     armed      = false;
  };
