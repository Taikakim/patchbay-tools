// Owner: GHOST-NOTE (created 2026-12-30)
#include "model.h"

#include "ggml-alloc.h"
#include "ggml-backend.h"
#include "ggml-cpu.h"
#include "ggml.h"
#include "gguf.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <filesystem>
#include <stdexcept>
#ifdef _WIN32
#define NOMINMAX
#include <windows.h>
#endif

namespace {
constexpr int CONTEXT_STEP = 1024; // the attention cache grows by this many tokens
constexpr int BATCH = 512;         // tokens computed at once while reading a phrase
constexpr int SLIDE = 1024;        // a sequence that is too long loses this many at once, so that the cache lasts a while
constexpr int TOKENS = 18816;      // melody.cpp needs the scores of these

std::filesystem::path program() {
#ifdef _WIN32
    std::wstring path(32768, L'\0');
    path.resize(GetModuleFileNameW(nullptr, path.data(), (DWORD) path.size()));
    return path;
#else
    return std::filesystem::read_symlink("/proc/self/exe");
#endif
}

struct Layer {
    ggml_tensor *attn_norm, *q, *k, *v, *out, *ff_norm, *up, *up_bias, *down, *down_bias;
};
} // namespace

struct Model::State {
    ggml_backend_t backend = nullptr;
    ggml_threadpool_t pool = nullptr;
    void (*pool_free)(ggml_threadpool_t) = nullptr;
    gguf_context* file = nullptr;
    ggml_context* weights = nullptr;
    ggml_backend_buffer_t weights_buffer = nullptr;
    ggml_gallocr_t alloc = nullptr;

    int dim = 0, heads = 0, head = 0, rotary = 0, vocab = 0, longest = 0;
    float rope_base = 0, eps = 0;
    ggml_tensor *embedding = nullptr, *final_norm = nullptr, *to_logits = nullptr;
    std::vector<Layer> layers;

    ggml_context* cache = nullptr;
    ggml_backend_buffer_t cache_buffer = nullptr;
    std::vector<ggml_tensor*> keys, values; // [dim, room] per layer
    int room = 0;

    std::vector<int> seen; // the tokens the cache holds
    std::vector<float> scores;

    ~State() {
        if (alloc) ggml_gallocr_free(alloc);
        drop_cache();
        if (weights_buffer) ggml_backend_buffer_free(weights_buffer);
        if (weights) ggml_free(weights);
        if (file) gguf_free(file);
        if (backend) ggml_backend_free(backend);
        if (pool && pool_free) pool_free(pool);
    }

    void drop_cache() {
        if (cache_buffer) ggml_backend_buffer_free(cache_buffer);
        if (cache) ggml_free(cache);
        cache_buffer = nullptr;
        cache = nullptr;
        keys.clear();
        values.clear();
        seen.clear();
        room = 0;
    }

    double number(const char* key) const {
        const int64_t i = gguf_find_key(file, key);
        if (i < 0) throw std::runtime_error(std::string("the model file has no ") + key);
        switch (gguf_get_kv_type(file, i)) {
            case GGUF_TYPE_UINT32: return gguf_get_val_u32(file, i);
            case GGUF_TYPE_FLOAT32: return gguf_get_val_f32(file, i);
            default: throw std::runtime_error(std::string("the model file has an unusable ") + key);
        }
    }

    ggml_tensor* tensor(const std::string& name, int64_t a, int64_t b = 1) const {
        ggml_tensor* t = ggml_get_tensor(weights, name.c_str());
        if (!t || t->ne[0] != a || t->ne[1] != b) throw std::runtime_error("the model file has no usable " + name);
        return t;
    }

    void start_backend(int threads) {
        // Only from the program's own folder: the current one is the caller's.
        const std::string folder = program().parent_path().u8string();
        ggml_backend_load_all_from_path(folder.c_str()); // the processor back end that fits this processor best
        backend = ggml_backend_init_by_type(GGML_BACKEND_DEVICE_TYPE_CPU, nullptr);
        if (!backend) throw std::runtime_error("no processor back end was found next to the program");
        ggml_backend_reg_t reg = ggml_backend_dev_backend_reg(ggml_backend_get_device(backend));
        const auto get = [&](const char* name) { return ggml_backend_reg_get_proc_address(reg, name); };
        const auto set_threads = (ggml_backend_set_n_threads_t) get("ggml_backend_set_n_threads");
        const auto pool_new = (decltype(&ggml_threadpool_new)) get("ggml_threadpool_new");
        const auto set_pool = (decltype(&ggml_backend_cpu_set_threadpool)) get("ggml_backend_cpu_set_threadpool");
        pool_free = (decltype(pool_free)) get("ggml_threadpool_free");
        if (set_threads) set_threads(backend, threads);
        if (pool_new && set_pool && pool_free) {
            ggml_threadpool_params params = ggml_threadpool_params_default(threads);
            params.poll = 0; // waiting threads sleep: Bitwig comes first
            pool = pool_new(&params);
            if (pool) set_pool(backend, pool);
        }
    }

    void load(const std::string& path) {
        file = gguf_init_from_file(path.c_str(), {/*no_alloc=*/true, /*ctx=*/&weights});
        if (!file) throw std::runtime_error("the model file can't be read: " + path);
        dim = (int) number("melody.dim");
        heads = (int) number("melody.heads");
        head = (int) number("melody.head_dim");
        rotary = (int) number("melody.rotary_dim");
        vocab = (int) number("melody.vocab");
        longest = (int) number("melody.context");
        rope_base = (float) number("melody.rope_base");
        eps = (float) number("melody.norm_eps");
        const int depth = (int) number("melody.layers"), wide = (int) number("melody.ff_dim"), inner = heads * head;
        if (dim < 1 || heads < 1 || head < 1 || rotary < 2 || rotary > head || vocab < TOKENS || longest <= SLIDE || depth < 1) {
            throw std::runtime_error("the model file is of another kind: " + path);
        }
        embedding = tensor("embedding", dim, vocab);
        final_norm = tensor("final_norm", dim);
        to_logits = tensor("logits", dim, vocab);
        for (int i = 0; i < depth; i++) {
            const std::string at = "layer." + std::to_string(i) + ".";
            layers.push_back({tensor(at + "attn_norm", dim), tensor(at + "q", dim, inner), tensor(at + "k", dim, inner),
                              tensor(at + "v", dim, inner), tensor(at + "out", inner, dim), tensor(at + "ff_norm", dim),
                              tensor(at + "up", dim, wide), tensor(at + "up_bias", wide), tensor(at + "down", wide, dim),
                              tensor(at + "down_bias", dim)});
        }
        weights_buffer = ggml_backend_alloc_ctx_tensors(weights, backend);
        if (!weights_buffer) throw std::runtime_error("there isn't enough memory for the model");
        std::unique_ptr<FILE, int (*)(FILE*)> in(fopen(path.c_str(), "rb"), fclose);
        std::vector<char> bytes;
        for (ggml_tensor* t = ggml_get_first_tensor(weights); t; t = ggml_get_next_tensor(weights, t)) {
            const size_t at = gguf_get_data_offset(file) + gguf_get_tensor_offset(file, gguf_find_tensor(file, t->name));
            bytes.resize(ggml_nbytes(t));
            if (!in || fseeko(in.get(), (off_t) at, SEEK_SET) != 0 || fread(bytes.data(), 1, bytes.size(), in.get()) != bytes.size()) {
                throw std::runtime_error("the model file is incomplete; download it again: " + path);
            }
            ggml_backend_tensor_set(t, bytes.data(), 0, bytes.size());
        }
        alloc = ggml_gallocr_new(ggml_backend_get_default_buffer_type(backend));
    }

    /// Room for `tokens` in the attention cache. Growing it empties it.
    void make_room(int tokens) {
        if (tokens <= room) return;
        drop_cache();
        const int wanted = std::min(longest, (tokens / CONTEXT_STEP + 1) * CONTEXT_STEP);
        cache = ggml_init({ggml_tensor_overhead() * (2 * layers.size() + 1), nullptr, /*no_alloc=*/true});
        for (size_t i = 0; i < layers.size(); i++) {
            keys.push_back(ggml_new_tensor_2d(cache, GGML_TYPE_F16, heads * head, wanted));
            values.push_back(ggml_new_tensor_2d(cache, GGML_TYPE_F16, heads * head, wanted));
        }
        cache_buffer = ggml_backend_alloc_ctx_tensors(cache, backend);
        if (!cache_buffer) throw std::runtime_error("there isn't enough memory for a phrase this long");
        room = wanted;
    }

    /// Computes n tokens that follow the `past` ones in the cache; reads the last one's scores if wanted.
    void run(const int* tokens, int n, int past, bool read) {
        const size_t nodes = 64 * layers.size() + 64;
        std::unique_ptr<ggml_context, void (*)(ggml_context*)> own(
                ggml_init({ggml_tensor_overhead() * nodes + ggml_graph_overhead_custom(nodes, false), nullptr, true}), ggml_free);
        ggml_context* c = own.get();
        ggml_cgraph* graph = ggml_new_graph_custom(c, nodes, false);
        const int all = past + n;

        ggml_tensor* ids = ggml_new_tensor_1d(c, GGML_TYPE_I32, n);
        ggml_tensor* places = ggml_new_tensor_1d(c, GGML_TYPE_I32, n);
        ggml_set_input(ids);
        ggml_set_input(places);
        ggml_tensor* mask = nullptr; // one token looks back at everything
        if (n > 1) {
            mask = ggml_new_tensor_2d(c, GGML_TYPE_F16, all, n);
            ggml_set_input(mask);
        }

        const auto norm = [&](ggml_tensor* x, ggml_tensor* gamma) { return ggml_mul(c, ggml_norm(c, x, eps), gamma); };
        ggml_tensor* x = ggml_get_rows(c, embedding, ids);
        for (size_t i = 0; i < layers.size(); i++) {
            const Layer& l = layers[i];
            ggml_tensor* in = norm(x, l.attn_norm);
            const auto turned = [&](ggml_tensor* weight) { // [head, heads, n], positions turned in
                return ggml_rope_ext(c, ggml_reshape_3d(c, ggml_mul_mat(c, weight, in), head, heads, n), places, nullptr, rotary,
                                     GGML_ROPE_TYPE_NORMAL, 0, rope_base, 1, 0, 1, 0, 0);
            };
            ggml_tensor* q = ggml_permute(c, turned(l.q), 0, 2, 1, 3);
            const auto kept = [&](ggml_tensor* store, ggml_tensor* now) { // writes the new part, returns all of it
                const size_t row = ggml_row_size(store->type, store->ne[0]);
                ggml_tensor* part = ggml_view_2d(c, store, store->ne[0], n, row, row * past);
                ggml_build_forward_expand(graph, ggml_cpy(c, now, part));
                ggml_tensor* whole = ggml_view_3d(c, store, head, heads, all, ggml_row_size(store->type, head), row, 0);
                return ggml_permute(c, whole, 0, 2, 1, 3);
            };
            ggml_tensor* k = kept(keys[i], ggml_reshape_2d(c, turned(l.k), heads * head, n));
            ggml_tensor* v = kept(values[i], ggml_mul_mat(c, l.v, in));
            ggml_tensor* seen_now = ggml_flash_attn_ext(c, q, k, v, mask, 1 / std::sqrt((float) head), 0, 0);
            x = ggml_add(c, x, ggml_mul_mat(c, l.out, ggml_reshape_2d(c, seen_now, heads * head, n)));
            ggml_tensor* up = ggml_add(c, ggml_mul_mat(c, l.up, norm(x, l.ff_norm)), l.up_bias);
            x = ggml_add(c, x, ggml_add(c, ggml_mul_mat(c, l.down, ggml_gelu_erf(c, up)), l.down_bias));
        }
        ggml_tensor* result = x;
        if (read) {
            ggml_tensor* last = ggml_view_2d(c, x, dim, 1, x->nb[1], x->nb[1] * (n - 1));
            result = ggml_mul_mat(c, to_logits, norm(last, final_norm));
        }
        ggml_set_output(result);
        ggml_build_forward_expand(graph, result);
        if (!ggml_gallocr_alloc_graph(alloc, graph)) throw std::runtime_error("there isn't enough memory to compute");

        std::vector<int32_t> at(n);
        for (int i = 0; i < n; i++) at[i] = past + i;
        ggml_backend_tensor_set(ids, tokens, 0, n * sizeof(int32_t));
        ggml_backend_tensor_set(places, at.data(), 0, n * sizeof(int32_t));
        if (mask) {
            std::vector<ggml_fp16_t> open((size_t) all * n, ggml_fp32_to_fp16(0));
            const ggml_fp16_t shut = ggml_fp32_to_fp16(-INFINITY);
            for (int i = 0; i < n; i++) std::fill(open.begin() + (size_t) i * all + past + i + 1, open.begin() + (size_t) (i + 1) * all, shut);
            ggml_backend_tensor_set(mask, open.data(), 0, open.size() * sizeof(ggml_fp16_t));
        }
        if (ggml_backend_graph_compute(backend, graph) != GGML_STATUS_SUCCESS) throw std::runtime_error("computing failed");
        if (read) {
            scores.resize(vocab);
            ggml_backend_tensor_get(result, scores.data(), 0, vocab * sizeof(float));
        }
    }
};

Model::Model(const std::string& path, int threads) : s(new State) {
    s->start_backend(threads);
    s->load(path);
}

Model::~Model() = default;

const std::vector<float>& Model::logits(const std::vector<int>& whole) {
    if (whole.empty()) throw std::invalid_argument("no tokens");
    const size_t over = whole.size() > (size_t) s->longest ? whole.size() - s->longest : 0;
    const std::vector<int> seq(whole.begin() + (over + SLIDE - 1) / SLIDE * SLIDE, whole.end());
    for (int t : seq) {
        if (t < 0 || t >= s->vocab) throw std::invalid_argument("not a token");
    }
    s->make_room((int) seq.size());
    const size_t both = std::min(s->seen.size(), seq.size() - 1); // the last one is always computed: its scores are asked for
    const int past = (int) (std::mismatch(seq.begin(), seq.begin() + both, s->seen.begin()).first - seq.begin());
    s->seen.resize(past); // if computing fails, what follows is unknown
    for (int i = past; i < (int) seq.size(); i += BATCH) {
        if (i > past) pause();
        const int n = std::min(BATCH, (int) seq.size() - i);
        s->run(seq.data() + i, n, i, i + n == (int) seq.size());
        s->seen.insert(s->seen.end(), seq.begin() + i, seq.begin() + i + n);
    }
    return s->scores;
}
