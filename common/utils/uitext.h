#pragma once

#include <string>
#include <string_view>

namespace zenkit { class DaedalusScript; }

// Texts OpenGothic adds to the game's own UI (touch buttons, radial wheels, mobile settings), in the game's language.
// Gothic fonts are single-byte code pages, so the language follows the installed game rather than the phone.
namespace UiText {
  enum class Lang { EN, DE, PL, RU };

  // Reads the game's language from the strings of a script, such as MENU.DAT
  void detect(const zenkit::DaedalusScript& script);
  Lang language();

  // The translation of an English text in the game's code page, or the text itself
  std::string_view tr(std::string_view en);

  // Save names are stored in UTF-8, older saves have them in the code page of the game that wrote them
  bool        isUtf8(std::string_view text);
  std::string toUtf8(std::string_view codePage);
  // False when the fonts of the game's language don't have all letters of the text
  bool        toCodePage(std::string_view utf8, std::string& out);
  // Letters, digits, spaces and dots are allowed, if the interface can draw them
  bool        appendTyped(std::string& utf8, char32_t cp);
  void        removeLast (std::string& utf8);
  }
