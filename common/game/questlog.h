#pragma once

#include <vector>
#include <string>
#include <cstdint>

class Serialize;

class QuestLog final {
  public:
    QuestLog();

    enum class Status : uint8_t {
      Running  = 1,
      Success  = 2,
      Failed   = 3,
      Obsolete = 4
      };

    enum Section : uint8_t {
      Mission = 0,
      Note    = 1
      };

    struct Quest {
      std::string name;
      Section     section=Section::Mission;
      Status      status =Status::Running;

      std::vector<std::string> entry;

      /// script constants that hold the title: unlike the title they are the same in every language of the game
      std::vector<std::string> topics;
      std::vector<std::string> aliases;
      bool                     unknownTopic = false;
      bool                     guessedSection = false;
      };

    Quest& add      (std::string_view name, Section s);
    void   setStatus(std::string_view name, Status  s);
    bool   addEntry (std::string_view name, std::string_view entry);
    /// the journal shows the newest topic first: LOG_MoveToTop of the mods makes a topic the newest
    void   moveToTop(std::string_view name);

    void   save(Serialize &fout);
    void   load(Serialize &fin);

    size_t questCount() const { return quests.size(); }
    auto   quest(size_t i) const -> const Quest& { return quests[i]; }
    auto   quest(size_t i) -> Quest& { return quests[i]; }
    bool   hasUnknownTopics() const;


  private:
    Quest* find(std::string_view name);

    std::vector<Quest> quests;
  };
