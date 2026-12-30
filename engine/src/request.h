// Owner: GHOST-NOTE (created 2026-12-30)
// Reads one line of the protocol.
#pragma once

#include "melody.h"

#include "../third_party/json.hpp"

#include <cmath>
#include <cstdint>

using json = nlohmann::json;

namespace {
constexpr const char* NO_SELECTION = "Select some notes first";
constexpr const char* UNREADABLE = "The request could not be read";

struct Unreadable {};

double number(const json& v) {
    if (!v.is_number() || !std::isfinite(v.get<double>())) throw Unreadable{};
    return v.get<double>();
}

long long whole(const json& v, long long low, long long high) {
    if (!v.is_number_integer()) throw Unreadable{};
    if (v.is_number_unsigned() && v.get<uint64_t>() > (uint64_t) INT64_MAX) throw Unreadable{};
    const long long n = v.get<long long>();
    if (n < low || n > high) throw Unreadable{};
    return n;
}

bool yes(const json& v) {
    if (!v.is_boolean()) throw Unreadable{};
    return v.get<bool>();
}

const json& list(const json& v) {
    if (!v.is_array()) throw Unreadable{};
    return v;
}

double above_zero(const json& v) {
    const double n = number(v);
    if (!(n > 0)) throw Unreadable{};
    return n;
}

/// One line from stdin. `error` is the reply to a line that can't be used; `cancel` stops what is running.
struct Item {
    bool end = false, cancel = false;
    Request request;
    json error;
};

Item parse(const std::string& text) {
    constexpr int BIG = 1'000'000'000;
    Item item;
    try {
        const json j = json::parse(text);
        if (j == json{{"cancel", true}}) {
            item.cancel = true;
            return item;
        }
        if (!j.is_object() || j.at("task") != "continue") throw Unreadable{};
        Request& r = item.request;
        r.id = whole(j.at("id"), -INT64_MAX, INT64_MAX);
        r.takes = (int) whole(j.at("takes"), 1, 1000);
        r.seed = whole(j.at("seed"), -INT64_MAX / 1000 + BIG, INT64_MAX / 1000 - BIG);
        r.tempo = above_zero(j.at("tempo"));
        r.length = above_zero(j.at("length_beats"));
        r.variety = number(j.at("variety"));
        if (r.variety < 0 || r.variety > 100) throw Unreadable{};
        r.shape = j.at("shape").get<std::string>();
        if (r.shape != "free" && r.shape != "rise" && r.shape != "fall" && r.shape != "arch") throw Unreadable{};
        if (!j.at("max_jump").is_null()) r.max_jump = (int) whole(j.at("max_jump"), 0, 127);
        if (!j.at("range").is_null()) {
            const json& span = list(j.at("range"));
            if (span.size() != 2) throw Unreadable{};
            r.range = {(int) whole(span[0], -BIG, BIG), (int) whole(span[1], -BIG, BIG)};
        }
        const bool in_key = yes(j.at("in_key"));
        if (!j.at("key").is_null()) {
            const long long root = whole(j.at("key").at("root"), -BIG, BIG);
            std::set<int> scale;
            for (const json& s : list(j.at("key").at("scale"))) scale.insert((int) (((root + whole(s, -BIG, BIG)) % 12 + 12) % 12));
            if (in_key) r.scale = scale;
        }
        for (const json& n : list(j.at("notes"))) {
            if (std::abs(number(n.at("start"))) > 1e7 || std::abs(number(n.at("length"))) > 1e7) throw Unreadable{};
            r.notes.push_back({number(n.at("start")), number(n.at("length")), (int) whole(n.at("key"), 0, 127), number(n.at("velocity"))});
        }
        if (j.contains("follow")) r.follow = number(j["follow"]);
        if (r.follow < 0 || r.follow > 100) throw Unreadable{};
        if (j.contains("progress")) r.progress = yes(j["progress"]);
        if (j.contains("guide") && !j["guide"].is_null()) {
            for (const json& p : list(j["guide"])) {
                if (list(p).size() != 2) throw Unreadable{};
                r.guide.push_back({number(p[0]), number(p[1])});
                if (r.guide.size() > 1 && r.guide.back().first < r.guide[r.guide.size() - 2].first) throw Unreadable{};
            }
            if (r.guide.size() < 2 || r.guide.front().first >= r.guide.back().first) throw Unreadable{};
            for (const Note& n : r.notes) {
                if (n.start >= r.guide.front().first) throw Unreadable{};
            }
        }
        if (r.notes.empty()) item.error = {{"id", r.id}, {"error", NO_SELECTION}};
    } catch (const Unreadable&) {
        item.error = {{"id", nullptr}, {"error", UNREADABLE}};
    } catch (const json::exception&) {
        item.error = {{"id", nullptr}, {"error", UNREADABLE}};
    }
    return item;
}
} // namespace
