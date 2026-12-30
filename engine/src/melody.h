// Owner: GHOST-NOTE (created 2026-12-30)
// Continues a selected melody line with the model, under the user's limits. No model code and no input or output here.
#pragma once

#include <functional>
#include <optional>
#include <set>
#include <string>
#include <utility>
#include <vector>

/// Times are in the clip's beats, velocity is 0 to 1.
struct Note {
    double start, length;
    int key;
    double velocity;
};

struct Request {
    long long id = 0;
    double tempo = 120;
    std::vector<Note> notes; // the line to continue; never empty
    std::optional<std::set<int>> scale; // pitch classes the new notes keep to
    double length = 4;                  // beats; not used with a guide
    int takes = 1;
    double variety = 50; // 0 to 100
    std::optional<int> max_jump; // semitones
    std::optional<std::pair<int, int>> range;
    std::string shape = "free"; // free, rise, fall, arch; not used with a guide
    long long seed = 0;
    std::vector<std::pair<double, double>> guide; // {beat, pitch}: a drawn direction, or empty
    double follow = 25; // 0 to 100: how closely to keep to the guide or shape
    bool progress = false;
};

/// The scores of every token to come after these.
using Step = std::function<const std::vector<float>&(const std::vector<int>&)>;

/// The take is no longer wanted.
struct Stopped {};

/// One take of new notes after the line; empty if none came. `stopped` is asked at every choice, and once it is true the
/// take throws Stopped. `tell` gets how much is made, 0 to 1. Throws std::runtime_error when the request can't be followed.
std::vector<Note> continue_line(const Request& r, int take, const Step& step, const std::function<bool()>& stopped,
                                const std::function<void(double)>& tell);

/// Exposed for the tests.
std::vector<int> allowed_pitches(int low, int high, std::optional<int> max_jump, const std::optional<std::set<int>>& scale,
                                 std::optional<int> previous);
double guide_height(const std::vector<std::pair<double, double>>& points, double beat);
