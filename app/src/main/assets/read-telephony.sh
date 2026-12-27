#!/system/bin/sh
# 只读电话提供程序的固定路径。输出由应用接收，不能在终端直接运行并显示。
PATH=/system/bin:/system/xbin
export PATH
[ "$(id -u)" = 0 ] || exit 40

find_db() {
    for package in com.android.providers.telephony com.google.android.providers.telephony com.android.phone; do
        for base in /data/user_de/0 /data/user/0 /data/data; do
            for name in telephony.db siminfo.db; do
                file="$base/$package/databases/$name"
                if [ -f "$file" ] && [ -r "$file" ] && [ -s "$file" ]; then
                    printf '%s\n' "$file"
                    return 0
                fi
            done
        done
    done
    return 1
}
db=$(find_db) || exit 41

# 复制前后校验各文件，避免读取数据库写入过程中的不一致快照。
fingerprint() {
    for file in "$db" "$db-wal" "$db-journal"; do
        if [ -s "$file" ]; then
            size=$(stat -c %s "$file") || return 1
            [ "$size" -le 67108864 ] || return 1
            sha256sum "$file" || return 1
        fi
    done
}
before=$(fingerprint) || exit 42
# 以字节数分帧。只输出到 su 的标准输出，文件由应用以自己的 UID 创建。
for file in "$db" "$db-wal" "$db-journal"; do
    if [ -s "$file" ]; then
        stat -c %s "$file" || exit 42
        cat "$file" || exit 42
    else
        printf '0\n'
    fi
done
after=$(fingerprint) || exit 42
[ "$before" = "$after" ] || exit 43
