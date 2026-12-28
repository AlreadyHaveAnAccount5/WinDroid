// What is on a drive: drive DIR > list.  One line for each file and directory below DIR, sorted by path:
//   type (f, d or l), size, time of the last change in ns, Windows' attributes, its security descriptor in hex or -, path
// The kernel keeps the last two beside a file as user.nt.attributes and user.nt.security.
//
// drive DIR attributes.tsv sets the attributes of an image, as the app does when it unpacks one. Each line has a path
// on drive C: and the attributes, as w10m-image writes them; every path must be there.
#include <errno.h>
#include <fts.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/xattr.h>

static int by_name(const FTSENT** a, const FTSENT** b) { return strcmp((*a)->fts_name, (*b)->fts_name); }

static int set_attributes(const char* dir, const char* list) {
    FILE* f = fopen(list, "r");
    if (!f) return perror(list), 1;
    char line[PATH_MAX], path[2 * PATH_MAX];
    int n = 0;
    while (fgets(line, sizeof line, f)) {
        char* tab = strrchr(line, '\t');
        if (!tab) return fprintf(stderr, "no attributes in: %s", line), 1;
        *tab = 0;
        for (char* c = line; *c; ++c) if (*c == '\\') *c = '/';
        const unsigned attributes = strtoul(tab + 1, NULL, 16);
        snprintf(path, sizeof path, "%s/%s", dir, line);
        if (setxattr(path, "user.nt.attributes", &attributes, 4, 0)) return perror(path), 1;
        ++n;
    }
    printf("%d files and directories with attributes\n", n);
    return 0;
}

int main(int argc, char** argv) {
    if (argc == 3) return set_attributes(argv[1], argv[2]);
    if (argc != 2) return fprintf(stderr, "drive DIR [attributes.tsv]\n"), 2;
    char* dirs[] = {argv[1], NULL};
    FTS* all = fts_open(dirs, FTS_PHYSICAL | FTS_NOCHDIR, by_name);
    if (!all) return perror(argv[1]), 1;
    const size_t skip = strlen(argv[1]);
    static unsigned char sd[65536];
    for (FTSENT* e; (errno = 0, e = fts_read(all));) {
        if (e->fts_info == FTS_DP || e->fts_level == 0) continue;
        if (e->fts_info == FTS_ERR || e->fts_info == FTS_DNR || e->fts_info == FTS_NS) return fprintf(stderr, "%s: %s\n", e->fts_path, strerror(e->fts_errno)), 1;
        const struct stat* s = e->fts_statp;
        unsigned attributes = 0;
        if (lgetxattr(e->fts_path, "user.nt.attributes", &attributes, 4) < 0) attributes = 0;
        ssize_t n = lgetxattr(e->fts_path, "user.nt.security", sd, sizeof sd);
        if (n < 0 && errno != ENODATA && !S_ISLNK(s->st_mode)) return perror(e->fts_path), 1;
        if (strchr(e->fts_path, '\n')) return fprintf(stderr, "a name with a line break\n"), 1;
        printf("%c\t%lld\t%lld%09ld\t%x\t", S_ISDIR(s->st_mode) ? 'd' : S_ISLNK(s->st_mode) ? 'l' : 'f', S_ISDIR(s->st_mode) ? 0ll : (long long)s->st_size,
               (long long)s->st_mtim.tv_sec, s->st_mtim.tv_nsec, attributes);
        if (n <= 0) putchar('-');
        for (ssize_t i = 0; i < n; ++i) printf("%02x", sd[i]);
        printf("\t%s\n", e->fts_path + skip + 1);
    }
    return errno ? (perror("fts_read"), 1) : fflush(stdout) ? 1 : 0;
}
