#include "directmemory.h"

#include <Tempest/Log>

#include <exception>

#include "commandline.h"
#include "hookaddresses.h"
#include "logbudget.h"
#include "world/objects/item.h"
#include "world/objects/npc.h"
#include "world/world.h"

using namespace Tempest;
using namespace Compatibility;

// Archolos 2.0 no longer hooks some places of the engine from its scripts. Its list of engine patches (KM_Patches.mod)
// calls functions of the scripts by name there, and these are the same calls.

void DirectMemory::setupArcholos() {
  if(!CommandLine::inst().isArcholos2())
    return;
  auto function = [this](const char* name) -> zenkit::DaedalusSymbol* {
    auto* sym = vm.find_symbol_by_name(name);
    if(sym==nullptr || sym->type()!=zenkit::DaedalusDataType::FUNCTION) {
      Log::e("DMA: Archolos 2.0 has no function ",name);
      return nullptr;
      }
    return sym;
    };
  archolos.perFrame         = function("KM_PERFRAME");
  archolos.keyEvent         = function("GAME_KEYEVENT");
  archolos.canOpenInventory = function("C_CANOPENINVENTORY");
  archolos.canProgressTime  = function("C_CANPROGRESSTIME");
  archolos.canFocusNpc      = function("C_CANFOCUSNPC");
  archolos.showFocusBar     = function("C_SHOWFOCUSBAR");
  archolos.forceUntransform = function("C_FORCEUNTRANSFORM");
  archolos.canUntransform   = function("C_CANUNTRANSFORM");
  archolos.canBlock         = function("C_CANPARADEBLOCK");
  archolos.canJumpBack      = function("C_CANPARADEJUMP");
  archolos.isUnlootable     = function("C_ISUNLOOTABLE");
  archolos.worldName        = function("GETWORLDNAME");

  // They hide the items of a body that must not be looted by changing the engine's list of the items. canLoot() decides that here.
  for(auto name:{"B_FUCKITEMFLAGS","B_UNFUCKITEMFLAGS"})
    if(function(name)!=nullptr)
      vm.override_function(name,[](std::shared_ptr<zenkit::INpc>) {});
  }

bool DirectMemory::askArcholos(zenkit::DaedalusSymbol* func, bool fallback, Npc* self, Npc* other) {
  if(func==nullptr)
    return fallback;
  auto* gs = vm.global_self();
  auto* go = vm.global_other();
  auto  bakSelf  = gs->get_instance();
  auto  bakOther = go->get_instance();
  if(self!=nullptr)
    gs->set_instance(self->handlePtr());
  if(other!=nullptr)
    go->set_instance(other->handlePtr());

  bool ret = fallback;
  try {
    ret = vm.call_function<int>(func)!=0;
    }
  catch(const std::exception& e) {
    if(logBudget("archolos-callback"))
      Log::e("DMA: ",func->name()," has failed: ",e.what());
    }
  gs->set_instance(bakSelf);
  go->set_instance(bakOther);
  return ret;
  }

void DirectMemory::tickArcholos() {
  if(archolos.perFrame!=nullptr) {
    try {
      vm.call_function(archolos.perFrame);
      }
    catch(const std::exception& e) {
      if(logBudget("archolos-callback"))
        Log::e("DMA: ",archolos.perFrame->name()," has failed: ",e.what());
      }
    }
  auto* pl = gameScript.world().player();
  if(pl!=nullptr && pl->isTransformed() && askArcholos(archolos.forceUntransform,false))
    pl->transformBack();
  }

bool DirectMemory::canProgressTime() {
  return askArcholos(archolos.canProgressTime,true);
  }

bool DirectMemory::canUntransform() {
  return askArcholos(archolos.canUntransform,true);
  }

bool DirectMemory::canFocusNpc(Npc& player, Npc& npc) {
  constexpr size_t AIV_PARTYMEMBER = 15;
  if(archolos.canFocusNpc!=nullptr)
    return askArcholos(archolos.canFocusNpc,true,&npc);
  // CoM 1.x (HIDEFOCUSFORPARTYMEMBERS): the companions are not in the focus of a player with a weapon
  return !hidesPartyFocus() || player.weaponState()==WeaponState::NoWeapon || npc.handle().aivar[AIV_PARTYMEMBER]==0;
  }

bool DirectMemory::showsFocusBar(Npc& npc) {
  constexpr size_t AIV_PARTYMEMBER = 15;
  if(archolos.showFocusBar!=nullptr)
    return askArcholos(archolos.showFocusBar,true,&npc);
  return !hidesPartyFocus() || npc.handle().aivar[AIV_PARTYMEMBER]==0;
  }

bool DirectMemory::canBlock(Npc& npc, Npc& attacker, bool fallback) {
  return askArcholos(archolos.canBlock,fallback,&npc,&attacker);
  }

bool DirectMemory::canJumpBack(Npc& npc, Npc& attacker) {
  return askArcholos(archolos.canJumpBack,true,&npc,&attacker);
  }

bool DirectMemory::canLoot(Npc& npc) {
  if(archolos.isUnlootable==nullptr)
    return true;
  try {
    return vm.call_function<int>(archolos.isUnlootable,npc.handlePtr())==0;
    }
  catch(const std::exception& e) {
    if(logBudget("archolos-callback"))
      Log::e("DMA: ",archolos.isUnlootable->name()," has failed: ",e.what());
    }
  return true;
  }

/// The dexterity is compared with a random number below this one when a lock pick may break
uint32_t DirectMemory::lockPickBreakRange(uint32_t fallback) {
  HookRegs r;
  r.ecx = fallback;
  if(!fireHook(HookAdr::LockPickBreak,r) || int32_t(r.ecx)<=0)
    return fallback;
  return r.ecx;
  }

/// oCAIHuman shoots: the crossbows with several bolts skip the reload animation until they are empty
void DirectMemory::eventShoot(Npc& npc) {
  if(!hasHook(HookAdr::DoShootArrow))
    return;
  HookRegs r;
  r.ecx = ptrOf(npc);
  fireHook(HookAdr::DoShootArrow,r);
  }

void DirectMemory::eventTradeBegin() {
  HookRegs r;
  fireHook(HookAdr::TradeBegin,r);
  }

/// oCAIArrow::ReportCollisionToAI: the hook sets the chance of a hit to zero for the arrows of the player at the companions
bool DirectMemory::canArrowHit(Npc& shooter, Npc& target) {
  if(!hasHook(HookAdr::ArrowCollision))
    return true;
  constexpr uint32_t ShooterOffset = 92;
  const ptr32_t arrow = mem32.alloc(ShooterOffset+4,"oCAIArrow");
  if(arrow==0)
    return true;
  mem32.writeInt(arrow+ShooterOffset,int32_t(ptrOf(shooter)));

  constexpr size_t HitChance = 5; // [esp+24]
  constexpr size_t Target    = 6; // [esp+28]
  HookRegs r;
  r.ebp = arrow;
  r.args.resize(Target+1);
  r.args[HitChance] = 100;
  r.args[Target]    = int32_t(ptrOf(target));
  fireHook(HookAdr::ArrowCollision,r);
  mem32.free(arrow);
  return r.args[HitChance]!=0;
  }
