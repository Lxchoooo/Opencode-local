// Explicit su-only entry point. No setuid, shared mounts, or fallback to a simulated UID.
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <netdb.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/file.h>
#include <sys/mount.h>
#include <sys/stat.h>
#include <sys/wait.h>
#include <unistd.h>
#include <zlib.h>

struct entry { const char *path,*link; unsigned kind,offset,size,mode; };
#include "image.h"
__asm__(".pushsection .rodata\n.global oc_image\n.hidden oc_image\noc_image:\n.incbin \"image.z\"\n.popsection");
extern const unsigned char oc_image[];

static void fail(const char *step) {
    fprintf(stderr,"Linux root: %s (%s)\n",step,strerror(errno));
    exit(125);
}
static void check(int result,const char *step) { if(result<0)fail(step); }
static void directory(const char *name) {
    struct stat st;
    check(lstat(name,&st),name);
    if(!S_ISDIR(st.st_mode) || st.st_uid!=0 || (st.st_mode & 0022)){
        errno=EPERM; fail("unsafe root directory");
    }
}
static void install_image(void) {
    char pending[]=".install-XXXXXX";
    if(!mkdtemp(pending))fail("create temporary Alpine");
    check(chdir(pending),"enter staging");
    uLongf size=RAW_BYTES;
    unsigned char *raw=malloc(size);
    if(!raw || uncompress(raw,&size,oc_image,PACKED_BYTES)!=Z_OK || size!=RAW_BYTES){
        errno=EIO; fail("unpack Alpine");
    }
    for(size_t i=0;i<sizeof(files)/sizeof(files[0]);i++){
        const struct entry *f=&files[i];
        if(f->kind==0)check(mkdir(f->path,f->mode),f->path);
        else if(f->kind==2)check(symlink(f->link,f->path),f->path);
        else{
            int fd=open(f->path,O_CREAT|O_EXCL|O_WRONLY|O_NOFOLLOW,f->mode);
            check(fd,f->path);
            for(size_t off=0;off<f->size;){
                ssize_t n=write(fd,raw+f->offset+off,f->size-off);
                if(n<=0)fail("write Alpine");
                off+=n;
            }
            check(close(fd),"close Alpine file");
        }
    }
    free(raw);
    check(mkdir("work",0700),"work");
    check(chdir(".."),"leave staging");
    check(rename(pending,"alpine-3.22"),"commit image");
}
// Refresh the official repository address with Android DNS only for package operations.
static void resolve_repo(const char *android_ip) {
    const char *host="dl-cdn.alpinelinux.org";
    struct addrinfo hints={.ai_socktype=SOCK_STREAM}, *list=NULL;
    unsigned char ipbuf[16];
    if(android_ip && inet_pton(AF_INET,android_ip,ipbuf)!=1 && inet_pton(AF_INET6,android_ip,ipbuf)!=1){
        errno=EINVAL; fail("invalid repository address");
    }
    if(!android_ip && getaddrinfo(host,NULL,&hints,&list)){
        sleep(1);
        int rc=getaddrinfo(host,NULL,&hints,&list);
        if(rc){fprintf(stderr,"DNS Alpine: %s\n",gai_strerror(rc));return;}
    }
    directory("etc");
    char tmp[]="etc/.oc-hosts-XXXXXX";
    int fd=mkstemp(tmp);
    check(fd,"temporary hosts");
    dprintf(fd,"127.0.0.1 localhost\n::1 localhost\n");
    for(struct addrinfo *it=list;it;it=it->ai_next){
        char ip[NI_MAXHOST];
        if(!getnameinfo(it->ai_addr,it->ai_addrlen,ip,sizeof(ip),NULL,0,NI_NUMERICHOST))
            dprintf(fd,"%s %s\n",ip,host);
    }
    if(android_ip)dprintf(fd,"%s %s\n",android_ip,host);
    if(list)freeaddrinfo(list);
    check(close(fd),"hosts");
    check(rename(tmp,"etc/hosts"),"hosts");
}
int main(int argc,char **argv) {
    if(getuid()!=0 || geteuid()!=0){fputs("Linux root: UID 0 required\n",stderr);return 126;}
    if((argc!=3 && argc!=4) || strlen(argv[1])!=32 || strspn(argv[1],"0123456789abcdef")!=32 || !*argv[2])return 126;
    umask(0077);
    check(unshare(CLONE_NEWNS),"private mount namespace");
    check(mount(NULL,"/",NULL,MS_REC|MS_PRIVATE,NULL),"isolate mounts");
    check(chdir("/data/local"),"Android local storage");
    char home[80];
    snprintf(home,sizeof(home),"oc-alpine-%s",argv[1]);
    if(mkdir(home,0700)<0 && errno!=EEXIST)fail("create storage");
    directory(home);
    check(chdir(home),"enter storage");
    int lock=open(".lock",O_CREAT|O_NOFOLLOW|O_RDWR|O_CLOEXEC,0600);
    check(lock,"open lock");
    check(flock(lock,LOCK_EX),"lock");
    umask(0022);
    if(access("alpine-3.22",F_OK)<0 && errno==ENOENT)install_image();
    directory("alpine-3.22");
    check(chdir("alpine-3.22"),"enter Alpine");
    directory("proc");
    directory("dev");
    check(mount("/proc","proc",NULL,MS_BIND,NULL),"bind proc");
    check(mount(NULL,"proc",NULL,MS_BIND|MS_REMOUNT|MS_RDONLY|MS_NOSUID|MS_NODEV|MS_NOEXEC,NULL),"read-only proc");
    const char *nodes[]={"/dev/null","/dev/zero","/dev/random","/dev/urandom","/dev/tty",NULL};
    for(int j=0;nodes[j];j++){
        const char *dst=nodes[j]+1;
        int fd=open(dst,O_CREAT|O_NOFOLLOW|O_WRONLY|O_NONBLOCK,0600);
        check(fd,dst);
        struct stat st;
        check(fstat(fd,&st),dst);
        if(!S_ISREG(st.st_mode)){errno=EINVAL;fail(dst);}
        close(fd);
        check(mount(nodes[j],dst,NULL,MS_BIND,NULL),dst);
    }
    if(strstr(argv[2],"apk "))resolve_repo(argc==4?argv[3]:NULL);
    check(chroot("."),"chroot");
    check(chdir("/work"),"/work");
    char *const args[]={"/bin/sh","-c",argv[2],NULL};
    char *const env[]={"PATH=/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin","HOME=/root","USER=root","TERM=xterm-256color","LANG=C.UTF-8","OC_LINUX_MODE=chroot",NULL};
    if(access("/oc-bootstrap",F_OK)==0){
        directory("/oc-bootstrap");
        pid_t child=fork();
        check(child,"bootstrap");
        if(!child){
            char *const setup[]={"/bin/sh","-c","apk --no-network add /oc-bootstrap/*.apk >/dev/null && rm /oc-bootstrap/*.apk && rmdir /oc-bootstrap",NULL};
            execve(setup[0],setup,env);
            _exit(125);
        }
        int status;
        check(waitpid(child,&status,0),"wait for apk");
        if(!WIFEXITED(status) || WEXITSTATUS(status)!=0){
            fputs("Linux root: erro ao instalar htop offline.\n",stderr);
            return 125;
        }
    }
    close(lock);
    execve(args[0],args,env);
    fail("Alpine shell");
}
