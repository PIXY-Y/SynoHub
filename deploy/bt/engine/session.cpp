#include <libtorrent/session.hpp>
#include <libtorrent/settings_pack.hpp>
#include <libtorrent/torrent_info.hpp>
#include <libtorrent/torrent_handle.hpp>
#include <libtorrent/torrent_status.hpp>
#include <libtorrent/alert_types.hpp>
#include <libtorrent/load_torrent.hpp>
#include <libtorrent/magnet_uri.hpp>
#include <libtorrent/read_resume_data.hpp>
#include <libtorrent/write_resume_data.hpp>
#include <libtorrent/bdecode.hpp>

#include <atomic>
#include <chrono>
#include <csignal>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <memory>
#include <poll.h>
#include <sstream>
#include <thread>
#include <unistd.h>
#include <sys/stat.h>

namespace lt = libtorrent;
namespace fs = std::filesystem;
using namespace std::chrono_literals;
static volatile std::sig_atomic_t stopped = 0;
static void stop(int) { stopped = 1; }

static std::string readfile(fs::path const& p, size_t limit) {
    auto n = fs::file_size(p);
    if(n == 0 || n > limit) throw std::runtime_error("invalid input size");
    std::string data(static_cast<size_t>(n),'\0');
    std::ifstream f(p,std::ios::binary);
    if(!f.read(&data[0],static_cast<std::streamsize>(n))) throw std::runtime_error("input unreadable");
    return data;
}
static std::string quote(std::string const& s) {
    std::ostringstream out; out<<'"';
    for(unsigned char c:s) {
        if (c=='"' || c=='\\') out<<'\\'<<c;
        else if(c<32) out<<"?";
        else out<<c;
    }
    out<<'"';return out.str();
}
static std::string hex(lt::sha1_hash const& h) {
    static char const* digits="0123456789abcdef";std::string s;
    for(int i=0;i<20;i++){auto v=static_cast<unsigned char>(h[i]);s+=digits[v>>4];s+=digits[v&15];}return s;
}
static void no_link(lt::bdecode_node const& n) {
    if(n.dict_find_string_value("attr").find('l')!=lt::string_view::npos || n.dict_find("symlink path"))
        throw std::runtime_error("torrent symlinks are not supported");
}
static void component(lt::string_view raw) {
    std::string s(raw.data(),raw.size());
    if(s.empty()||s=="."||s==".."||s.size()>255||s.find_first_of("/\\:")!=std::string::npos ||
       std::any_of(s.begin(),s.end(),[](unsigned char b){return b<32||b==127;}))
        throw std::runtime_error("invalid torrent path component");
}
static void tree(lt::bdecode_node const& n,int depth=0) {
    if(depth>96||n.type()!=lt::bdecode_node::dict_t) throw std::runtime_error("invalid torrent file tree");
    for(int i=0;i<n.dict_size();++i){auto v=n.dict_at(i);if(v.first.empty()) no_link(v.second);else{component(v.first);tree(v.second,depth+1);}}
}
static void metadata(lt::torrent_info const& ti) {
    lt::error_code ec; auto n=lt::bdecode(ti.info_section(),ec);
    if(ec||n.type()!=lt::bdecode_node::dict_t)throw std::runtime_error("invalid torrent metadata");
    component(n.dict_find_string_value("name"));
    if(auto d=n.dict_find_string("name.utf-8"))component(d.string_value());
    no_link(n);
    if(auto f=n.dict_find_list("files"))for(int i=0;i<f.list_size();i++){
        auto e=f.list_at(i); no_link(e);
        for(auto k:{"path","path.utf-8"})if(auto path=e.dict_find_list(k))
            for(int x=0;x<path.list_size();x++)component(path.list_at(x).string_value());
    }
    if(auto f=n.dict_find_dict("file tree"))tree(f);
    auto const& files=ti.files();
    for(auto i:files.file_range()){
        if((files.file_flags(i)&lt::file_storage::flag_symlink)!=lt::file_flags_t{}) throw std::runtime_error("torrent symlink refused");
        auto p=fs::path(files.file_path(i));if(p.is_absolute())throw std::runtime_error("absolute path refused");
        for(auto const& x:p)component(x.string());
    }
}
static void dis(lt::add_torrent_params const& p,bool priv) {
    auto hs=p.ti?p.ti->info_hashes():p.info_hashes;
    std::cout<<"{\"discovery\":true,\"hashes\":[";
    bool comma=false; if(hs.has_v1()){std::cout<<quote(hex(hs.v1));comma=true;}
    if(hs.has_v2()){if(comma)std::cout<<",";std::cout<<quote(hex(lt::sha1_hash(hs.v2.data())));}
    std::cout<<"],\"private\":"<<(priv?"true":"false")<<",\"trackers\":[";
    comma=false; for(auto const& t:p.trackers){if(comma)std::cout<<',';std::cout<<quote(t);comma=true;}
    std::cout<<"]}"<<std::endl;
}
static void emit(char const* state,lt::torrent_status const& s,std::string const& name) {
    std::cout<<"{\"state\":"<<quote(state);if(!name.empty())std::cout<<",\"name\":"<<quote(name);std::cout<<",\"done\":"<<s.total_wanted_done<<",\"total\":"<<s.total_wanted
        <<",\"speed\":"<<s.download_payload_rate<<",\"uploadSpeed\":"<<s.upload_payload_rate<<",\"payloadUp\":"<<s.all_time_upload<<",\"payloadDown\":"<<s.all_time_download<<",\"peers\":"<<s.num_peers<<"}"<<std::endl;
}
static void save(fs::path const& name,lt::add_torrent_params const& p) {
    auto v=lt::write_resume_data_buf(p);auto tmp=name.string()+".tmp";
    {std::ofstream f(tmp,std::ios::binary|std::ios::trunc); f.write(v.data(),static_cast<std::streamsize>(v.size()));
     if(!f)throw std::runtime_error("resume write failed");}
    fs::rename(tmp,name);
}
int main(int argc,char**argv) {
    std::string tf,mf,dest,resume,peerID;
    try {
        for(int i=1;i+1<argc;i+=2){std::string k=argv[i],v=argv[i+1];
            if(k=="--torrent")tf=v;else if(k=="--magnet-file")mf=v;else if(k=="--dest")dest=v;
            else if(k=="--resume")resume=v;else if(k=="--peer-id")peerID=v;else throw std::runtime_error("unsupported argument");}
        if((tf.empty()==mf.empty())||!fs::is_directory(dest)||fs::is_symlink(dest)||resume.empty()||peerID.size()!=20)
            throw std::runtime_error("invalid engine request");
        ::umask(0077);std::signal(SIGTERM,stop);std::signal(SIGINT,stop);
        auto p=mf.empty()?lt::load_torrent_buffer(readfile(tf,4*1024*1024)):lt::parse_magnet_uri(readfile(mf,16384));
        if(!p.ti && !p.info_hashes.has_v1()&&!p.info_hashes.has_v2())throw std::runtime_error("missing torrent hash");
        auto expected=p.ti?p.ti->info_hashes():p.info_hashes;
        if(p.ti)metadata(*p.ti);
        if(fs::exists(resume)){
            auto bytes=readfile(resume,16*1024*1024);auto r=lt::read_resume_data(bytes);
            auto got=r.ti?r.ti->info_hashes():r.info_hashes;
            if((expected.has_v1()&&expected.v1!=got.v1)||(expected.has_v2()&&expected.v2!=got.v2))throw std::runtime_error("resume hash mismatch");
            if(p.ti)r.ti=p.ti;
            r.trackers=p.trackers; r.tracker_tiers=p.tracker_tiers;
            r.renamed_files.clear(); r.save_path=dest; p=std::move(r);
        }
        if(p.ti)metadata(*p.ti);
        for(auto const& e:fs::recursive_directory_iterator(dest))if(e.is_symlink())throw std::runtime_error("destination contains a symlink");
        if((p.ti && p.ti->priv())||(!p.ti && !p.trackers.empty())){p.flags|=lt::torrent_flags::disable_pex;p.peers.clear();}
        std::string display_name = p.ti ? p.ti->name() : "";auto source=p;dis(source,p.ti?p.ti->priv():!p.trackers.empty());   // A magnet with trackers may reference a private swarm.
        p.save_path=dest;p.flags &= ~(lt::torrent_flags::paused|lt::torrent_flags::auto_managed|lt::torrent_flags::seed_mode);
        p.flags|=lt::torrent_flags::disable_dht|lt::torrent_flags::disable_lsd;
        p.trackers.clear();p.tracker_tiers.clear();p.flags|=lt::torrent_flags::override_trackers;
        p.url_seeds.clear();p.http_seeds.clear();p.flags|=lt::torrent_flags::override_web_seeds;
        bool pending=!p.ti;if(pending)p.flags|=lt::torrent_flags::upload_mode;else p.flags&=~lt::torrent_flags::upload_mode;
        lt::settings_pack cfg;
        cfg.set_str(lt::settings_pack::listen_interfaces,"");
        cfg.set_str(lt::settings_pack::peer_fingerprint,peerID);
        cfg.set_bool(lt::settings_pack::enable_upnp,false);cfg.set_bool(lt::settings_pack::enable_natpmp,false);
        cfg.set_bool(lt::settings_pack::enable_lsd,false);cfg.set_bool(lt::settings_pack::enable_dht,false);
        cfg.set_bool(lt::settings_pack::enable_incoming_tcp,false);cfg.set_bool(lt::settings_pack::enable_incoming_utp,false);
        cfg.set_bool(lt::settings_pack::enable_outgoing_utp,false);cfg.set_bool(lt::settings_pack::enable_outgoing_tcp,true);
        cfg.set_int(lt::settings_pack::connections_limit,100);cfg.set_int(lt::settings_pack::alert_mask,
            int(lt::alert_category::storage|lt::alert_category::status|lt::alert_category::error));
        lt::session ses(cfg);auto h=ses.add_torrent(p);
        auto last=std::chrono::steady_clock::now()-5s;auto saved=std::chrono::steady_clock::now();
        bool stopping=false;auto deadline=saved;
        std::string inbox;
        for(;;) {
            lt::torrent_status s=h.status(); if(s.errc)throw std::runtime_error("torrent storage or metadata error");
            if(pending&&s.has_metadata){auto ti=h.torrent_file();if(ti){metadata(*ti);source.ti=std::make_shared<lt::torrent_info>(*ti);
                display_name=ti->name();dis(source,ti->priv());if(!ti->priv())h.unset_flags(lt::torrent_flags::disable_pex);h.unset_flags(lt::torrent_flags::upload_mode);pending=false;}}
            auto now=std::chrono::steady_clock::now();
            if(!stopping && !pending && s.is_seeding){emit("completed",s,display_name);return 0;}
            if(stopped && !stopping){stopping=true;h.pause();h.save_resume_data(lt::torrent_handle::save_info_dict|lt::torrent_handle::flush_disk_cache);deadline=now+20s;}
            if(!stopping&&now-saved>30s){h.save_resume_data(lt::torrent_handle::save_info_dict);saved=now;}
            std::vector<lt::alert*> alerts;ses.pop_alerts(&alerts);
            for(auto a:alerts){
                if(auto r=lt::alert_cast<lt::save_resume_data_alert>(a)){
                    save(resume,r->params);if(stopping){emit("paused",s,display_name);return 75;}
                } else if(lt::alert_cast<lt::save_resume_data_failed_alert>(a)&&stopping) throw std::runtime_error("resume checkpoint failed");
            }
            if(stopping&&now>deadline)throw std::runtime_error("resume checkpoint timed out");
            if(now-last>=1s){emit(pending?"metadata":(s.state==lt::torrent_status::checking_files||s.state==lt::torrent_status::checking_resume_data)?"checking":"downloading",s,display_name); last=now;}
            pollfd fd{STDIN_FILENO,POLLIN,0};int rc=poll(&fd,1,150);
            if(rc>0&&(fd.revents&POLLIN)){
                char b[8192];auto n=read(STDIN_FILENO,b,sizeof(b));
                if(n>0)inbox.append(b,size_t(n));
                for(size_t x;(x=inbox.find('\n'))!=std::string::npos;){std::string line=inbox.substr(0,x);inbox.erase(0,x+1);
                    std::istringstream in(line);std::string ip;int port=0;
                    if(in>>ip>>port && port>0&&port<=65535 && !stopping){lt::error_code ec;auto addr=lt::make_address(ip,ec);if(!ec)h.connect_peer({addr,static_cast<unsigned short>(port)});}
                }
                if(inbox.size()>1024)inbox.clear();
            }else if(rc>0){if(fd.revents & POLLHUP)stopped=1;std::this_thread::sleep_for(120ms);}
        }
    }catch(std::exception const&e){std::cout<<"{\"state\":\"failed\",\"error\":"<<quote(e.what())<<"}"<<std::endl;return 1;}
}
