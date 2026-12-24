#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
// Invoked through command symlinks. The executable itself stays in the signed APK.
#include <limits.h>
#include <netdb.h>
#include <arpa/inet.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
static char root[PATH_MAX], native[PATH_MAX];
static char *path(const char *tail) {
    char *p = NULL;
    if (asprintf(&p, "%s/%s",root,tail)<0) exit(126);
    return p;
}
static int eq(const char *a,const char *b) { return strcmp(a,b)==0; }
// Use Android's resolver for the official package host, including on Private DNS.
// No network lookup for ordinary commands or explicit offline package operations.
static char *repository_hosts(int argc,char **argv) {
    if(argc<3 || !eq(argv[1],"apk")) return NULL;
    int fetch=0;
    for(int n=2;n<argc;n++){
        if(eq(argv[n],"--no-network")) return NULL;
        if(eq(argv[n],"add") || eq(argv[n],"update") || eq(argv[n],"upgrade") || eq(argv[n],"fetch"))fetch=1;
    }
    if(!fetch) return NULL;
    const char *host="dl-cdn.alpinelinux.org";
    struct addrinfo hints={.ai_socktype=SOCK_STREAM}, *list=NULL;
    if(getaddrinfo(host,NULL,&hints,&list)) return NULL;
    char *tmp=path("../hosts-XXXXXX"), *dest=path("../repository-hosts"), *bind=NULL;
    int fd=mkstemp(tmp);
    if(fd>=0){
        int count=0;
        dprintf(fd,"127.0.0.1 localhost\n::1 localhost\n");
        for(struct addrinfo *it=list;it;it=it->ai_next){
            char ip[NI_MAXHOST];
            if(!getnameinfo(it->ai_addr,it->ai_addrlen,ip,sizeof(ip),NULL,0,NI_NUMERICHOST)){
                dprintf(fd,"%s %s\n",ip,host);
                count++;
            }
        }
        close(fd);
        if(count && !rename(tmp,dest)){
            if(asprintf(&bind,"%s:/etc/hosts",dest)<0)bind=NULL;
        }else unlink(tmp);
    }
    freeaddrinfo(list);
    return bind;
}
int main(int argc,char **argv) {
    if (argc<1) return 126;
    const char *cmd=strrchr(argv[0],'/');
    cmd=cmd ? cmd+1 : argv[0];
    const char *home=getenv("OC_TOOLS_HOME");
    if (!home || *home!='/' || strlen(home)>=sizeof(root)) return 126;
    strcpy(root,home);
    ssize_t len=readlink("/proc/self/exe",native,sizeof(native)-1);
    if(len<=0 || len>=sizeof(native)-1 || !strrchr(native,'/')) return 126;
    *strrchr(native,'/')=0;
    char *libpath=NULL;
    if(asprintf(&libpath,"%s/addon/lib:%s/lib:%s/lib/jvm/java-21-openjdk/lib:%s/lib/jvm/java-21-openjdk/lib/server",root,root,root,root)<0) return 126;
    setenv("LD_LIBRARY_PATH",libpath,1);
    setenv("PREFIX",root,1);
    setenv("SSL_CERT_FILE",path("etc/tls/cert.pem"),1);
    char **args=calloc(argc+48,sizeof(char*));
    if(!args)return 126;
    int i=1;
    const char *exe=cmd;
    if(eq(cmd,"linux")){
        char *fs=path("../alpine-3.22");
        if(access(path("../alpine-3.22/bin/sh"),F_OK)!=0){
            exe="python3.14";
            setenv("PYTHONHOME",root,1);
            args[i++]="-P"; args[i++]="-S"; args[i++]="-B";
            args[i++]=path("addon/linux.py");
            args[i++]=path("bin/linux");
        }else{
            exe="proot";
            char *loader=NULL, *work=NULL, *dns=NULL;
            char *cwd=getcwd(NULL,0);
            if(!cwd || strchr(cwd,':') || asprintf(&work,"%s:/work",cwd)<0 ||
               asprintf(&loader,"%s/liboct_loader.so",native)<0 ||
               asprintf(&dns,"%s/../dns:/etc/resolv.conf",root)<0)return 126;
            setenv("PROOT_LOADER",loader,1);
            setenv("PROOT_TMP_DIR",path("../"),1);
            setenv("PROOT_DONT_POLLUTE_ROOTFS","1",1);
            args[i++]="-0"; args[i++]="-r"; args[i++]=fs;
            args[i++]="-b"; args[i++]="/dev";
            args[i++]="-b"; args[i++]="/proc";
            args[i++]="-b"; args[i++]=work;
            if(!access(path("../dns"),R_OK)){args[i++]="-b"; args[i++]=dns;}
            char *hosts=repository_hosts(argc,argv);
            if(hosts){args[i++]="-b"; args[i++]=hosts;}
            args[i++]="-w"; args[i++]="/work";
            args[i++]="/usr/bin/env"; args[i++]="-i";
            args[i++]="HOME=/root"; args[i++]="USER=root"; args[i++]="TERM=xterm-256color";
            args[i++]="LANG=C.UTF-8"; args[i++]="PATH=/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin";
            if(argc==1 || argv[1][0]=='-')args[i++]="/bin/sh";
        }
    }else if(eq(cmd,"python") || eq(cmd,"python3") || eq(cmd,"python3.14") || eq(cmd,"pip") || eq(cmd,"pip3")){
        exe="python3.14";
        setenv("PYTHONHOME",root,1);
        setenv("PYTHONUTF8","1",1);
        setenv("PYTHONDONTWRITEBYTECODE","1",1);
        if(!strncmp(cmd,"pip",3)){args[i++]="-m";args[i++]="pip";}
    }else if(eq(cmd,"node") || eq(cmd,"npm") || eq(cmd,"npx")){
        exe="node";
        setenv("NODE_EXTRA_CA_CERTS",path("etc/tls/cert.pem"),1);
        setenv("npm_config_script_shell","/system/bin/sh",1);
        setenv("npm_config_prefix",root,1);
        if(!eq(cmd,"node"))args[i++]=path(eq(cmd,"npm")?"lib/node_modules/npm/bin/npm-cli.js":"lib/node_modules/npm/bin/npx-cli.js");
    }else if(eq(cmd,"apktool") || eq(cmd,"jadx") || eq(cmd,"d8") || eq(cmd,"r8") || eq(cmd,"apksigner")){
        exe="java";
        args[i++]="-Xmx512m";
        if(eq(cmd,"apktool") || eq(cmd,"apksigner")){
            args[i++]="-jar";
            args[i++]=path(eq(cmd,"apktool")?"share/java/apktool.jar":"share/java/apksigner.jar");
        }else{
            args[i++]="-cp";
            args[i++]=path(eq(cmd,"jadx")?"share/java/jadx-1.5.7-all.jar":"share/java/d8.jar");
            args[i++]=eq(cmd,"jadx")?"jadx.cli.JadxCLI":eq(cmd,"d8")?"com.android.tools.r8.D8":"com.android.tools.r8.R8";
        }
    }
    if(strchr(exe,'/') || strlen(exe)>32)return 126;
    char *binary=NULL;
    if(asprintf(&binary,"%s/liboct_%s.so",native,exe)<0)return 126;
    args[0]=eq(exe,"python3.14")?path("bin/python3"):binary;
    for(int n=1;n<argc;n++)args[i++]=argv[n];
    execv(binary,args);
    perror(cmd);
    return 126;
}
