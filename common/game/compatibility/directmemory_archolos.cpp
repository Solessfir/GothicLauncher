#include "directmemory.h"

#include <Tempest/Log>

#include <algorithm>
#include <exception>

#include "commandline.h"
#include "hookaddresses.h"
#include "logbudget.h"
#include "game/questlog.h"
#include "utils/string_frm.h"
#include "world/objects/item.h"
#include "world/objects/npc.h"
#include "world/world.h"

using namespace Tempest;
using namespace Compatibility;

static constexpr size_t AIV_PARTYMEMBER = 15;

/// An overlay hides the ones below it, so a learned weapon skill takes the sprint away until the sprint is on top again
static void refreshSprintOverlays(Npc& npc) {
  constexpr std::string_view Sprint      = "HUMANS_SPRINT.MDS";
  constexpr std::string_view TorchSprint = "HUMANS_TORCH_SPRINT.MDS";

  auto moveToTop = [&npc](std::string_view overlay) {
    npc.delOverlay(overlay);
    npc.addOverlay(overlay,0);
    };

  const int sprint = npc.overlayDepth(Sprint);
  // spelled as in the scripts: Resources keeps a skeleton for every spelling
  for(auto name:{"HUMANS_1HST1.mds","HUMANS_1HST2.MDS","humans_2hST1.mds","humans_2hST2.mds","HUMANS_SPEAR.mds",
                 "humans_BowT1.mds","humans_BowT2.mds","humans_CBowT1.mds","humans_CBowT2.mds"}) {
    const int skill = npc.overlayDepth(name);
    if(skill>=0 && (sprint<0 || skill<sprint)) {
      moveToTop(Sprint);
      break;
      }
    }

  if(!npc.isUsingTorch())
    npc.delOverlay(TorchSprint);
  else if(npc.overlayDepth(TorchSprint)!=0)
    moveToTop(TorchSprint);
  }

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

  setupJournalPages();

  // the scripts read the mob from the memory of the character, which only knows the mob of the player
  if(function("NPC_GETCURRENTMOB")!=nullptr) {
    vm.override_function("NPC_GETCURRENTMOB",[this](std::shared_ptr<zenkit::INpc> ref) -> int32_t {
      auto* npc = ref==nullptr ? nullptr : reinterpret_cast<Npc*>(ref->user_ptr);
      auto* mob = npc==nullptr ? nullptr : npc->interactive();
      return mob==nullptr ? 0 : int32_t(mobPointer(*mob));
      });
    }

  // the scripts look for the overlays of a character in the memory of the engine
  if(function("OCNPC_HASOVERLAY")!=nullptr) {
    vm.override_function("OCNPC_HASOVERLAY",[](std::shared_ptr<zenkit::INpc> ref, std::string_view overlay) -> int32_t {
      auto* npc = ref==nullptr ? nullptr : reinterpret_cast<Npc*>(ref->user_ptr);
      return npc!=nullptr && npc->hasOverlay(overlay);
      });
    }
  if(function("BUFF_SPEED_TICK")!=nullptr && function("BUFF_GETNPC")!=nullptr) {
    vm.override_function("BUFF_SPEED_TICK",[this](int buff) {
      auto  ref = handles.instanceAt(ptr32_t(vm.call_function<int>("BUFF_GETNPC",buff)));
      auto* npc = dynamic_cast<zenkit::INpc*>(ref.get());
      if(npc!=nullptr && npc->user_ptr!=nullptr)
        refreshSprintOverlays(*reinterpret_cast<Npc*>(npc->user_ptr));
      });
    }
  // It makes the engine look up the aiming animations again after a change of the overlays. addOverlay() and delOverlay() do that.
  if(function("FIXAIMANIMS")!=nullptr)
    vm.override_function("FIXAIMANIMS",[](std::shared_ptr<zenkit::INpc>) {});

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

/// The sentries of Silbach can go on eating after Q102: silent, out of the focus of an armed hero and ignored by the monsters.
/// Archolos 2.0.4 repairs a save only once (Q102_FIXSILBACH). It lets them talk, but they stay in the scene, and a game that gets
/// there after the repair is not repaired at all.
void DirectMemory::releaseSilbachSentries() {
  constexpr int RepairDone = 2;
  auto* eating = vm.find_symbol_by_name("Q102_SENTRY_EAT");
  auto* repair = vm.find_symbol_by_name("INIT_ALWAYS.Q102_FIXSILBACH");
  auto* quest  = vm.find_symbol_by_name("MIS_Q103");
  auto* state  = vm.find_symbol_by_name("ZS_STAND_EATING_ONLYMEAT");
  auto* start  = vm.find_symbol_by_name("B_STARTOTHERROUTINE");
  if(!CommandLine::inst().isArcholos2() || eating==nullptr || repair==nullptr || quest==nullptr || state==nullptr || start==nullptr)
    return;
  // the repair also resets Viktor and the doors, and needs the flag for that
  if(repair->get_int()!=RepairDone || quest->get_int()<int(QuestLog::Status::Running))
    return;
  for(auto name:{"MIL_707_HARRY","MIL_708_DICKON","MIL_709_KIPPER","MIL_710_FOLKARD"}) {
    auto* sym = vm.find_symbol_by_name(name);
    auto* npc = sym==nullptr ? nullptr : gameScript.world().findNpcByInstance(sym->index());
    if(npc==nullptr)
      continue;
    eating->set_int(0);
    npc->handle().aivar[AIV_PARTYMEMBER] = 0;
    if(!npc->isInRoutine(ScriptFn(state->index())))
      continue;
    try {
      vm.call_function(start,npc->handlePtr(),std::string_view("START"));
      }
    catch(const std::exception& e) {
      Log::e("DMA: ",start->name()," has failed: ",e.what());
      }
    }
  }

void DirectMemory::tickArcholos() {
  if(!sentriesChecked) {
    sentriesChecked = true;
    releaseSilbachSentries();
    }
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
  if(archolos.canFocusNpc!=nullptr)
    return askArcholos(archolos.canFocusNpc,true,&npc);
  // CoM 1.x (HIDEFOCUSFORPARTYMEMBERS): the companions are not in the focus of a player with a weapon
  return !hidesPartyFocus() || player.weaponState()==WeaponState::NoWeapon || npc.handle().aivar[AIV_PARTYMEMBER]==0;
  }

bool DirectMemory::showsFocusBar(Npc& npc) {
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

/// Archolos 2.0 counts the gold of a trade when the hero has no trader any more
void DirectMemory::eventTradeBegin(Npc& trader) {
  if(auto* hero = gameScript.world().player())
    hero->handle().compat_trader = int32_t(ptrOf(trader));
  HookRegs r;
  fireHook(HookAdr::TradeBegin,r);
  }

void DirectMemory::eventTradeEnd() {
  if(auto* hero = gameScript.world().player())
    hero->handle().compat_trader = 0;
  }

/// oCAIArrow::ReportCollisionToAI: the hook sets the chance of a hit to zero for the arrows of the player at the companions
/// C_ITEM.MAGIC is a function of the item: it updates the description and the strength of the item for the current state of the hero.
void DirectMemory::updateItem(const Item& item) {
  const auto func = item.handle().magic;
  if(!CommandLine::inst().isArcholos2() || func==0 || vm.global_hero()->get_instance()==nullptr)
    return;
  auto* sym = vm.find_symbol_by_index(uint32_t(func));
  if(sym==nullptr || sym->type()!=zenkit::DaedalusDataType::FUNCTION)
    return;

  auto* global = vm.global_item();
  auto  bak    = global->get_instance();
  global->set_instance(item.handlePtr());
  try {
    vm.call_function(sym);
    }
  catch(const std::exception& e) {
    if(logBudget("archolos-item"))
      Log::e("DMA: ",sym->name()," has failed: ",e.what());
    }
  global->set_instance(bak);
  }

/// Documents have their number in C_ITEM.NUTRITION
void DirectMemory::noteItemUsed(const Item& item) {
  auto*         read = vm.find_symbol_by_name("DOCUMENTSREADSTATES");
  const int32_t id   = item.handle().nutrition;
  if(CommandLine::inst().isArcholos2() && read!=nullptr && 0<id && uint32_t(id)<read->count())
    read->set_int(1,uint16_t(id));
  }

bool DirectMemory::isUnreadDocument(const Item& item) const {
  auto&         h  = item.handle();
  const int32_t id = h.nutrition;
  if(!CommandLine::inst().isArcholos2() || (uint32_t(h.main_flag) & ITM_CAT_DOCS)==0 || id<=0)
    return false;
  auto* enabled = vm.find_symbol_by_name("UNREADDOCUMENTSLABELENABLED");
  auto* read    = vm.find_symbol_by_name("DOCUMENTSREADSTATES");
  if(enabled==nullptr || read==nullptr || enabled->get_int()==0)
    return false;
  return uint32_t(id)<read->count() && read->get_int(uint16_t(id))==0;
  }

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

void DirectMemory::callArcholos(std::string_view func) {
  auto* sym = vm.find_symbol_by_name(func);
  if(sym==nullptr || sym->type()!=zenkit::DaedalusDataType::FUNCTION)
    return;
  try {
    vm.call_function(sym);
    }
  catch(const std::exception& e) {
    if(logBudget("archolos-callback"))
      Log::e("DMA: ",func," has failed: ",e.what());
    }
  }

/// The scripts fill the pages through functions that change zCMenuItem of the engine. The menus of OpenGothic are not in the
/// memory of the layer, so these functions only collect the values here.
void DirectMemory::setupJournalPages() {
  auto collect = [this](const char* name, auto hook) {
    auto* sym = vm.find_symbol_by_name(name);
    if(sym!=nullptr && sym->type()==zenkit::DaedalusDataType::FUNCTION)
      vm.override_function(name,hook);
    };
  collect("ZCMENUITEMLIST__DELETECONTENT",[this](std::string_view) { journalTitles.clear(); });
  collect("ZCMENUITEMLIST__INSERTEND",[this](std::string_view title, std::string_view, std::string_view, std::string_view) {
    journalTitles.emplace_back(title);
    });
  collect("ZCMENUITEMTEXT_SETTEXT",[this](std::string_view item, std::string_view text) {
    journalValues.texts.emplace_back(item,text);
    });
  collect("ZCMENUITEM_INSERTBACK",[this](std::string_view item, std::string_view image) {
    journalValues.images.emplace_back(item,image);
    });
  collect("ZCMENUITEMTEXT_SETTOPLINE",[](std::string_view, int) {});
  }

auto DirectMemory::journalPage(std::string_view page) -> GameScript::JournalPage {
  GameScript::JournalPage ret;
  auto* unlocked = vm.find_symbol_by_name(string_frm(page,"UNLOCKED"));
  if(!CommandLine::inst().isArcholos2() || unlocked==nullptr || unlocked->get_int()==0)
    return ret;
  ret.unlocked = true;
  callArcholos(string_frm(page,"_SETTOPICS"));
  callArcholos(string_frm(page,"_CLEARTMP"));
  ret.titles = std::move(journalTitles);
  journalTitles.clear();

  auto* count = vm.find_symbol_by_name(string_frm(page,"COMPLETEDCOUNT"));
  auto* title = vm.find_symbol_by_name("PRINT_KMCOMPLETEDBOUNTIES");
  if(count!=nullptr && title!=nullptr)
    ret.summary = title->get_string()+std::to_string(count->get_int());
  return ret;
  }

auto DirectMemory::journalEntry(std::string_view page, int index) -> GameScript::JournalEntry {
  auto* selected = vm.find_symbol_by_name(string_frm(page,"_SELECTEDITEMID"));
  if(!CommandLine::inst().isArcholos2() || selected==nullptr)
    return {};
  journalValues = {};
  callArcholos(string_frm(page,"_SETTOPICS"));
  selected->set_int(index);
  callArcholos(string_frm(page,"_UPDATESELECTEDITEM"));
  // the sorted copies of the entries would get into the saves
  callArcholos(string_frm(page,"_CLEARTMP"));
  journalTitles.clear();
  return std::move(journalValues);
  }

auto DirectMemory::allocObject(std::string_view cls) -> ptr32_t {
  auto* sym = vm.find_symbol_by_name(cls);
  if(sym==nullptr || sym->type()!=zenkit::DaedalusDataType::CLASS)
    return 0;
  const ptr32_t ptr = mem32.alloc(uint32_t(sym->class_size()),"object of a dialog");
  if(ptr!=0)
    dialogObjects.blocks.push_back(ptr);
  return ptr;
  }

void DirectMemory::writeMember(ptr32_t obj, std::string_view member, int32_t value) {
  auto* sym = vm.find_symbol_by_name(member);
  if(obj!=0 && sym!=nullptr && sym->is_member())
    mem32.writeInt(obj+ptr32_t(sym->offset_as_member()),value);
  }

void DirectMemory::createDialogObjects(Npc& npc, const std::vector<GameScript::DlgChoice>& choices) {
  constexpr int ModeChoice = 2;
  eventDialogSelectionEnd();
  auto* manager = vm.find_symbol_by_name("MEM_INFORMATIONMAN");
  auto* text    = vm.find_symbol_by_name("OCINFOCHOICE.TEXT");
  const ptr32_t man  = allocObject("OCINFORMATIONMANAGER");
  const ptr32_t info = allocObject("OCINFO");
  const ptr32_t view = allocObject("ZCVIEWDIALOGCHOICE");
  if(manager==nullptr || text==nullptr || man==0 || info==0 || view==0)
    return;

  dialogObjects.view = view;
  dialogObjects.nr   = choices[0].handle->nr;
  writeMember(man, "OCINFORMATIONMANAGER.DLGCHOICE",       int32_t(view));
  writeMember(man, "OCINFORMATIONMANAGER.NPC",             int32_t(ptrOf(npc)));
  writeMember(man, "OCINFORMATIONMANAGER.INFO",            int32_t(info));
  writeMember(man, "OCINFORMATIONMANAGER.MODE",            ModeChoice);
  writeMember(info,"OCINFO.NR",                            dialogObjects.nr);
  writeMember(view,"ZCVIEWDIALOGCHOICE.ISACTIVATED",       1);
  writeMember(view,"ZCVIEWDIALOGCHOICE.CHOICES",           int32_t(choices.size()));
  // the hooks only check that the lines exist
  writeMember(view,"ZCVIEWDIALOGCHOICE.M_LISTLINES_ARRAY", int32_t(view));

  ptr32_t prev = 0;
  for(auto& c:choices) {
    const ptr32_t item = allocObject("OCINFOCHOICE");
    const ptr32_t node = allocObject("ZCLIST");
    if(item==0 || node==0)
      break;
    if(auto* str = mem32.deref<zString>(item+ptr32_t(text->offset_as_member()))) {
      memAssignString(*str,c.title);
      dialogObjects.texts.push_back(str->ptr);
      }
    writeMember(node,"ZCLIST.DATA",int32_t(item));
    if(prev==0)
      writeMember(info,"OCINFO.LISTCHOICES_NEXT",int32_t(node)); else
      writeMember(prev,"ZCLIST.NEXT",int32_t(node));
    prev = node;
    dialogObjects.titles.push_back(c.title);
    }
  dialogObjects.manager = manager->get_instance();
  mem_assigninst(int(manager->index()),int(man));
  dialogObjects.assigned = true;
  }

/// Archolos 2.0 follows the choice under the cursor: it shows the beard or the part of a house, and moves the pieces of the
/// board games. The other hooks of this place are replaced, see isHookReplaced().
void DirectMemory::eventDialogSelection(Npc& npc, const std::vector<GameScript::DlgChoice>& choices, size_t selected) {
  auto it = hooks.find(HookAdr::InfoManagerUpdate);
  if(!CommandLine::inst().isArcholos2() || it==hooks.end() || selected>=choices.size() || !choices[selected].isSubChoice ||
     choices[0].handle==nullptr) {
    eventDialogSelectionEnd();
    return;
    }

  auto sameTitle = [](const GameScript::DlgChoice& c, const std::string& title) { return c.title==title; };
  if(dialogObjects.view==0 || dialogObjects.nr!=choices[0].handle->nr ||
     !std::equal(choices.begin(),choices.end(),dialogObjects.titles.begin(),dialogObjects.titles.end(),sameTitle))
    createDialogObjects(npc,choices);
  if(dialogObjects.view==0)
    return;
  writeMember(dialogObjects.view,"ZCVIEWDIALOGCHOICE.CHOICESELECTED",int32_t(selected));

  const auto funcs = it->second;
  for(auto idx:funcs)
    if(auto* sym = vm.find_symbol_by_index(idx); sym!=nullptr && !isHookReplaced(sym->name()))
      callArcholos(sym->name());
  }

void DirectMemory::eventDialogSelectionEnd() {
  if(dialogObjects.assigned)
    vm.find_symbol_by_name("MEM_INFORMATIONMAN")->set_instance(dialogObjects.manager);
  for(auto ptr:dialogObjects.texts)
    mem32.free(ptr);
  for(auto ptr:dialogObjects.blocks)
    mem32.free(ptr);
  dialogObjects = {};
  }

/// ZS_Talk of Archolos 2.0 goes on until the information manager has got a character
void DirectMemory::eventTalk(Npc& npc) {
  writeMember(OCINFORMATIONMANAGER,"OCINFORMATIONMANAGER.NPC",int32_t(ptrOf(npc)));
  }
