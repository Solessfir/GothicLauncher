#include "../../common/utils/doubletap.h"

#include <iostream>
#include <stdexcept>

void check(bool ok, const char* message) {
  if(!ok) throw std::runtime_error(message);
  }

int main() {
  try {
    DoubleTap tap;
    check(!tap.tap(100,100,1000,1080,90),"A single tap does nothing");
    check(tap.tap(110,95,1200,1280,90),"A second quick tap nearby fires");
    check(!tap.tap(110,95,1400,1480,90),"A third tap starts a new pair");
    check(tap.tap(110,95,1600,1680,90),"The fourth tap completes it");
    tap.reset();
    check(!tap.tap(100,100,2000,2080,90),"First tap");
    check(!tap.tap(100,100,2331,2400,90),"A late second tap does not fire");
    check(tap.tap(100,100,2500,2580,90),"but counts as the first of the next pair");
    check(!tap.tap(100,100,3000,3080,90),"First tap");
    check(!tap.tap(300,100,3200,3280,90),"Taps far apart do not pair");
    tap.reset();
    check(!tap.tap(100,100,4000,4201,90),"A long press is not a tap");
    check(!tap.tap(100,100,4300,4380,90),"and cannot start a pair");
    tap.reset();
    check(!tap.tap(100,100,4500,4580,90),"A drag in between resets the pair");
    std::cout << "Double tap recognition tests passed\n";
    }
  catch(const std::exception& error) {
    std::cerr << error.what() << '\n';
    return 1;
    }
  }
